/**
 * 4Kings TV Desktop
 * IPTV player for Windows - companion to the 4Kings Android app.
 * Reads the same playlists from 4kings6114/IPTV.
 */
(() => {
  'use strict';

  // ---------------------------------------------------------------------------
  // Constants / Catalog (mirrors android RepoCatalog.kt)
  // ---------------------------------------------------------------------------
  const PAGES_BASE = 'https://4kings6114.github.io/IPTV/';
  const RAW_BASE = 'https://raw.githubusercontent.com/4kings6114/IPTV/main/';
  const REPO_WEB = 'https://github.com/4kings6114/IPTV';
  const RELEASES_URL = REPO_WEB + '/releases';
  const PLAYLIST_REQUEST_TIMEOUT_MS = 12000;
  const MANIFEST_REQUEST_TIMEOUT_MS = 6000;
  const MANIFEST_CACHE_TTL_MS = 5 * 60 * 1000;
  let publicationManifestCache = { value: null, ts: 0 };

  const PackCategory = {
    MAIN: 'MAIN',
    PROFILE: 'PROFILE',
    CATEGORY: 'CATEGORY',
    REGIONAL: 'REGIONAL',
    CUSTOM: 'CUSTOM',
  };

  const PACKS = [
    {
      id: 'full', path: 'playlist.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.MAIN,
      titleFa: 'همه شبکه‌ها (کامل)', titleEn: 'All Live Channels',
      subtitleFa: 'پلی‌لیست اصلی + لینک‌های جایگزین خودکار', subtitleEn: 'Complete verified playlist + auto backup mirrors',
      badge: 'ALL', p1: '#0EA5E9', p2: '#4F46E5',
    },
    {
      id: 'persian-hd', path: 'profile-persian-hd.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'فارسی HD', titleEn: 'Persian HD',
      subtitleFa: 'گلچین باکیفیت‌ترین شبکه‌های فارسی', subtitleEn: 'High-definition Persian channels',
      badge: 'FA·HD', p1: '#10B981', p2: '#0284C7',
    },
    {
      id: 'persian-clean', path: 'profile-persian-clean.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'فارسی تمیز', titleEn: 'Persian Clean',
      subtitleFa: 'بدون تکرار و لینک‌های ناپایدار', subtitleEn: 'Deduplicated clean Persian pack',
      badge: 'FA', p1: '#14B8A6', p2: '#0F766E',
    },
    {
      id: 'fa-en', path: 'profile-fa-en.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'فارسی و انگلیسی', titleEn: 'Persian & English',
      subtitleFa: 'ترکیب شبکه‌های فارسی و بین‌المللی انگلیسی', subtitleEn: 'Bilingual Persian & English selection',
      badge: 'FA+EN', p1: '#38BDF8', p2: '#6366F1',
    },
    {
      id: '4k-fhd', path: 'profile-4k-fhd.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: '4K و Full HD', titleEn: '4K & Full HD',
      subtitleFa: 'فقط بالاترین رزولوشن تصویر', subtitleEn: 'Ultra HD & 1080p streams only',
      badge: '4K', p1: '#F59E0B', p2: '#EA580C',
    },
    {
      id: 'sports-hd', path: 'profile-sports-hd.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'ورزشی HD', titleEn: 'Sports HD',
      subtitleFa: 'اولویت ۵۰/۶۰ فریم و کیفیت بالا', subtitleEn: 'High-FPS live sports feeds',
      badge: 'SPORT', p1: '#EF4444', p2: '#BE123C',
    },
    {
      id: 'cinema-hd', path: 'profile-cinema-hd.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'سینما و فیلم HD', titleEn: 'Cinema HD',
      subtitleFa: 'فیلم و سریال با کیفیت سینمایی', subtitleEn: 'HD movies & series channels',
      badge: 'FILM', p1: '#8B5CF6', p2: '#6D28D9',
    },
    {
      id: 'gaming-poker', path: 'profile-gaming-poker.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'ورزش‌های الکترونیک-پوکر', titleEn: 'Esports & Poker',
      subtitleFa: 'ورزش‌های الکترونیک، گیم و تورنمنت پوکر', subtitleEn: 'Esports, gaming & live poker',
      badge: 'GAME', p1: '#EC4899', p2: '#9333EA',
    },
    {
      id: 'music-pack', path: 'profile-music-pack.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'پکیج موزیک', titleEn: 'Music Pack',
      subtitleFa: 'موزیک‌تی‌وی و کنسرت‌های ۲۴ ساعته', subtitleEn: '24/7 music television & hits',
      badge: 'MUSIC', p1: '#06B6D4', p2: '#3B82F6',
    },
    {
      id: 'https-hls', path: 'profile-https-hls.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'فقط HTTPS / HLS', titleEn: 'HTTPS / HLS Only',
      subtitleFa: 'سازگارترین و امن‌ترین استریم‌ها', subtitleEn: 'Fastest secure HLS streams',
      badge: 'HLS', p1: '#22C55E', p2: '#15803D',
    },
    {
      id: 'low-bandwidth', path: 'profile-low-bandwidth.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'کم‌مصرف (اینترنت ضعیف)', titleEn: 'Low Bandwidth',
      subtitleFa: 'بهینه برای اینترنت موبایل و ترافیک کم', subtitleEn: 'Data-saving streams for mobile networks',
      badge: 'LITE', p1: '#64748B', p2: '#334155',
    },
    {
      id: 'smart-tv', path: 'profile-smart-tv.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.PROFILE,
      titleFa: 'اسمارت تی‌وی', titleEn: 'Smart TV Ready',
      subtitleFa: 'فیلتر شده برای حداکثر پایداری', subtitleEn: 'Maximum compatibility stable feeds',
      badge: 'TV', p1: '#475569', p2: '#1E293B',
    },
    {
      id: 'cat-persian', path: 'persian.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.CATEGORY,
      titleFa: 'همه فارسی‌ها', titleEn: 'All Persian',
      subtitleFa: 'مجموعه کامل شبکه‌های فارسی‌زبان', subtitleEn: 'All Persian-language channels',
      badge: 'IR', p1: '#059669', p2: '#047857',
    },
    {
      id: 'cat-news', path: 'news.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.CATEGORY,
      titleFa: 'خبری', titleEn: 'News',
      subtitleFa: 'اخبار زنده فارسی و جهان', subtitleEn: 'Live global & Persian news',
      badge: 'NEWS', p1: '#2563EB', p2: '#1D4ED8',
    },
    {
      id: 'cat-sports', path: 'sports.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.CATEGORY,
      titleFa: 'ورزشی', titleEn: 'Sports',
      subtitleFa: 'تمام شبکه‌های ورزشی زنده', subtitleEn: 'All live sports channels',
      badge: 'LIVE', p1: '#DC2626', p2: '#991B1B',
    },
    {
      id: 'cat-movies', path: 'movies.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.CATEGORY,
      titleFa: 'فیلم و سریال', titleEn: 'Movies',
      subtitleFa: 'کانال‌های فیلم، سینما و سریال', subtitleEn: 'All movie & drama channels',
      badge: 'MOV', p1: '#7C3AED', p2: '#5B21B6',
    },
    {
      id: 'cat-music', path: 'music.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.CATEGORY,
      titleFa: 'موزیک', titleEn: 'Music',
      subtitleFa: 'کانال‌های موسیقی و ویدیوکلیپ', subtitleEn: 'All music video channels',
      badge: 'MUS', p1: '#0891B2', p2: '#0E7490',
    },
    {
      id: 'cat-kids', path: 'kids.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.CATEGORY,
      titleFa: 'کودک و انیمیشن', titleEn: 'Kids',
      subtitleFa: 'کارتون، انیمیشن و کودک', subtitleEn: 'Family, cartoons & kids',
      badge: 'KIDS', p1: '#F97316', p2: '#EA580C',
    },
    {
      id: 'cat-gaming', path: 'gaming.m3u',
      alternativesPath: 'playlist-alternatives.m3u', backupPath: 'playlist-backup.m3u',
      category: PackCategory.CATEGORY,
      titleFa: 'ورزش‌های الکترونیک-پوکر', titleEn: 'Esports & Poker',
      subtitleFa: 'ای‌اسپورتس و پوکر زنده', subtitleEn: 'Esports & live poker streams',
      badge: 'GG', p1: '#D946EF', p2: '#A21CAF',
    },
    {
      id: 'eastasia', path: 'eastasia/playlist.m3u',
      alternativesPath: 'eastasia/playlist-alternatives.m3u', backupPath: 'eastasia/playlist-backup.m3u',
      category: PackCategory.REGIONAL,
      titleFa: 'پکیج شبکه‌های شرق آسیا', titleEn: 'East Asia Pack',
      subtitleFa: 'کرهٔ جنوبی، تایوان، تایلند، هنگ‌کنگ، چین، ژاپن و مغولستان با EPG اختصاصی', subtitleEn: 'Korea, Taiwan, Thailand, Hong Kong, China, Japan & Mongolia with EPG',
      badge: 'EA', p1: '#EF4444', p2: '#F97316',
    },
  ];

  const I18N = {
    fa: {
      library: 'کتابخانه',
      home: 'خانه',
      favorites: 'علاقه‌مندی‌ها',
      recent: 'آخرین‌ها',
      playlists: 'پلی‌لیست‌ها',
      openFile: 'باز کردن فایل M3U',
      addUrl: 'افزودن لینک M3U',
      ready: 'آماده',
      reload: 'بروزرسانی',
      all: 'همه',
      channels: 'کانال',
      searchPlaceholder: 'جستجوی شبکه...',
      showSmartHome: 'نمایش پیشنهادها',
      hideSmartHome: 'بستن پیشنهادها',
      selectChannel: 'یک شبکه را انتخاب کنید',
      selectChannelSub: 'برای پخش، روی یکی از شبکه‌ها در فهرست کلیک کنید',
      notPlayedYet: 'هنوز شبکه‌ای پخش نشده',
      noChannelFound: 'کانالی پیدا نشد',
      noChannelFoundSub: 'یک پلی‌لیست را انتخاب کنید یا جستجو را تغییر دهید.',
      loadingPlaylist: 'در حال دریافت پلی‌لیست...',
      loadingPlaylistSub: 'لطفاً صبر کنید',
      loadingFailed: 'خطا در دریافت پلی‌لیست',
      loadingFailedSub: 'اتصال اینترنت یا لینک را بررسی کنید و دوباره تلاش کنید.',
      retry: 'تلاش دوباره',
      aboutApp: 'درباره این برنامه',
      aboutText: '4Kings TV Desktop یک پخش‌کنندهٔ دسکتاپ برای پلی‌لیست‌های IPTV است؛ پلی‌لیست رسمی پروژه را بارگذاری می‌کند و می‌توانید فایل یا نشانی M3U دلخواه خود را نیز اضافه کنید. این برنامه مالک یا میزبان کانال‌ها و استریم‌ها نیست و دسترسی یا کیفیت سرویس‌های بیرونی را تضمین نمی‌کند. آزمون لینک فقط با درخواست شما اجرا می‌شود؛ محدودیت CORS یا شبکه ممکن است نتیجه را نامشخص کند. تنظیمات و پیشنهادها روی همین دستگاه نگهداری می‌شوند؛ خروجی JSON رمزگذاری‌نشده است و انتقال رمزگذاری‌شده نیاز به گذرواژهٔ جداگانه دارد. فقط از منابعی استفاده کنید که مجاز به دسترسی به آن‌ها هستید.',
      live: 'زنده',
      copyLink: 'کپی لینک',
      openInBrowser: 'باز کردن در مرورگر',
      streamHeaders: 'هدرهای پخش',
      streamHeadersTitle: 'تنظیم هدرهای پخش',
      streamHeadersSafety: 'تنظیم‌ها برای همین URL روی این دستگاه، بدون رمزگذاری ذخیره می‌شوند و در بکاپ نمی‌آیند. هدرها فقط به دامنه‌های URLهای منبع/آینه‌های همین کانال می‌روند؛ CDN با دامنهٔ دیگر عمداً هدر نمی‌گیرد. رمز، Cookie یا Authorization وارد نکنید. Origin در libVLC پشتیبانی نمی‌شود.',
      headerUserAgent: 'User-Agent',
      headerReferer: 'Referer',
      headerOrigin: 'Origin',
      headerReset: 'بازگشت به هدرهای پلی‌لیست',
      headerSave: 'ذخیره',
      headerSaved: 'هدرها ذخیره شدند؛ اگر پخش فعال باشد برای اعمال دوباره شروع می‌شود.',
      headerInvalid: 'Referer یا Origin باید یک URL معتبر HTTP/HTTPS باشد.',
      headerNoStream: 'ابتدا یک شبکه یا منبع پخش را انتخاب کنید.',
      addM3uTitle: 'افزودن لینک M3U',
      addM3uSub: 'یک لینک مستقیم به فایل .m3u یا .m3u8 وارد کنید.',
      nameOptional: 'نام (اختیاری)',
      playlistUrl: 'لینک پلی‌لیست',
      cancel: 'انصراف',
      add: 'افزودن',
      mainPacks: 'اصلی',
      profilePacks: 'پروفایل‌ها',
      categoryPacks: 'دسته‌بندی‌ها',
      regionalPacks: 'منطقه‌ای',
      customPacks: 'منابع شخصی',
      linkCopied: 'لینک کپی شد',
      noLink: 'لینکی برای کپی وجود ندارد',
      favAdded: 'به علاقه‌مندی‌ها اضافه شد',
      favRemoved: 'از علاقه‌مندی‌ها حذف شد',
      mirror: 'لینک',
      source: 'منبع',
      playing: 'در حال پخش',
      stopped: 'متوقف',
      error: 'خطا',
      noStream: 'استریمی برای پخش وجود ندارد',
      tryingMirror: 'تلاش برای لینک جایگزین...',
      allMirrorsFailed: 'همه لینک‌های این شبکه ناموفق بودند',
      fileLoaded: 'فایل بارگذاری شد',
      invalidPlaylistFile: 'این فایل پلی‌لیست M3U معتبر یا دارای کانال قابل‌قبول نیست.',
      epgImportFailed: 'EPG جدید بارگذاری نشد؛ اطلاعات قبلی حفظ شد.',
      urlAdded: 'لینک اضافه شد',
      invalidUrl: 'لینک معتبر نیست',
      desktopPlayer: 'پلیر دسکتاپ',
      customSource: 'منبع دلخواه',
      favoritesEmpty: 'هنوز شبکه‌ای به علاقه‌مندی‌ها اضافه نشده.',
      recentEmpty: 'هنوز شبکه‌ای پخش نشده است.',
      nowPlaying: 'در حال پخش',
      remove: 'حذف',
      openRepo: 'GitHub',
      releases: 'Releases',
      channelWord: 'کانال',
      officialRepo: 'مخزن رسمی 4Kings IPTV',
      settings: 'تنظیمات',
      appearance: 'ظاهر',
      theme: 'تم',
      accent: 'رنگ تأکیدی',
      fontSize: 'اندازه فونت',
      compactMode: 'حالت فشرده',
      playbackSettings: 'پخش',
      playbackEngine: 'موتور پخش',
      statsActiveEngine: 'موتور فعال',
      statsResolution: 'وضوح',
      statsBitrate: 'بیت‌ریت اعلام‌شده',
      statsBufferAhead: 'بافر پیش‌رو',
      bufferMeterScaleNote: 'مقیاس نمایشی ثابت از صفر تا ۳۰ ثانیه است و امتیاز کیفیت شبکه نیست.',
      statsLiveLatency: 'تأخیر زنده',
      statsCodec: 'کدک',
      statsDroppedFrames: 'فریم افتاده',
      statsUnknown: 'نامشخص',
      statsPausedLastSample: 'مکث — آخرین نمونه',
      statsEndedLastSample: 'پایان پخش — آخرین نمونه',
      bufferAdviceNonHls: 'وقفه ثبت شد؛ این موتور از پروفایل بافر HLS استفاده نمی‌کند، پس تغییری پیشنهاد نمی‌شود.',
      bufferAdviceUnknown: 'وقفه ثبت شد، اما بافر قابل‌اعتماد در دسترس نبود؛ توصیه‌ای ارائه نشد.',
      bufferAdviceAvailable: 'هنگام وقفه بافر پیش‌رو موجود بود؛ تغییر پروفایل بافر پیشنهاد نمی‌شود.',
      bufferAdviceConstrained: 'هنگام وقفه بافر کم بود، اما حالت کم‌تأخیر/کم‌مصرف یا صرفه‌جویی باتری بافر را محدود می‌کند؛ این مشاهده به‌تنهایی علت وقفه را مشخص نمی‌کند.',
      bufferAdviceTryLarger: 'هنگام وقفه بافر پیش‌رو کم بود. می‌توانید پروفایل «{profile}» را برای پخش بعدی امتحان کنید؛ این فقط راهنمایی است، نه تشخیص قطعی شبکه.',
      bufferAdviceAtMaximum: 'هنگام وقفه بافر پیش‌رو کم بود، اما پروفایل روی بیشترین اندازه است. این مشاهده به‌تنهایی علت وقفه را مشخص نمی‌کند.',
      bufferProfileLow: 'کم‌تأخیر',
      bufferProfileMedium: 'متعادل',
      bufferProfileHigh: 'پایدار',
      playbackSessionSummary: 'خلاصهٔ این نشست پخش',
      sessionPlayingTime: 'زمان پخش',
      sessionStallCount: 'وقفه‌های بافر',
      sessionStallDuration: 'مدت وقفه‌ها',
      sessionEngineBreakdown: 'زمان به‌تفکیک موتور',
      engineHtml5Native: 'HTML5 بومی',
      engineLibVlc: 'libVLC توکار',
      engineLibVlcFailed: 'libVLC ناموفق',
      enginePlaybackFailed: 'پخش ناموفق',
      engineStopped: 'متوقف',
      engineNotStarted: 'شروع نشده',
      playbackEngineDesc: 'انتخاب موتور فقط هنگام شروع پخش اعمال می‌شود؛ در حالت خودکار بازیابی محدود و بدون probe پس‌زمینه فعال است.',
      bufferProfile: 'پروفایل بافر',
      bufferProfileDesc: 'کم‌تأخیر بافر کوتاه‌تر دارد؛ پایدار بافر بزرگ‌تر و شروع کندتر. فقط HLS.js؛ پس از شروع پخش بعدی اعمال می‌شود.',
      checkCodecSupport: 'بررسی محلی کدک‌ها',
      codecSupportNote: 'فقط قابلیت اعلام‌شدهٔ همین دستگاه بررسی می‌شود؛ هیچ استریم یا نشانی شبکه‌ای آزمایش نمی‌شود. پشتیبانی اعلام‌شده تضمین پخش هر فایل نیست.',
      codecSupportNotChecked: 'گزارش کدک هنوز اجرا نشده است.',
      codecSupportChecking: 'در حال بررسی قابلیت‌های محلی کدک…',
      codecSupportFailed: 'گزارش قابلیت کدک در این دستگاه کامل نشد.',
      codecMse: 'MSE',
      codecHtml5: 'HTML5',
      codecMediaCapabilities: 'MediaCapabilities',
      codecSupported: 'پشتیبانی‌شده',
      codecPossible: 'احتمالی',
      codecUnsupported: 'پشتیبانی اعلام نشده',
      codecUnknown: 'نامشخص',
      codecSmooth: 'روان',
      codecPowerEfficient: 'کم‌مصرف',
      codecCurrentStream: 'کدک گزارش‌شدهٔ جریان جاری',
      codecLocalMatch: 'مقایسه با گزارش محلی',
      codecFamilyMatchNote: 'تطبیق بر اساس خانوادهٔ کدک است؛ profile/level دقیق تضمین نمی‌شود.',
      codecFamilyUnrecognized: 'خانوادهٔ کدک شناخته نشد.',
      codecNoCurrentCodec: 'کدک جاری از موتور گزارش نشده است.',
      autoFailover: 'بازیابی هوشمند پخش',
      resumeLast: 'ادامهٔ آخرین کانال',
      lowDataMode: 'حالت کم‌مصرف',
      syncSettings: 'پلی‌لیست و همگام‌سازی',
      autoRefresh: 'رفرش خودکار',
      playlistChangeNotifications: 'گزارش تغییرات پلی‌لیست',
      playlistChangeNotificationsDesc: 'پس از دریافت پلی‌لیست تازه، تعداد کانال‌های افزوده، حذف‌شده و تغییرکرده را نشان بده.',
      lastSync: 'آخرین همگام‌سازی',
      repoSource: 'منبع پروژه',
      syncNow: 'همگام‌سازی الان',
      clearCache: 'پاک کردن کش',
      importAdapters: 'آداپترهای واردسازی',
      importAdaptersNote: 'فقط manifest داده‌ای برای parserهای داخلی M3U/XMLTV؛ هیچ کدی اجرا نمی‌شود.',
      addImportAdapter: 'افزودن manifest JSON',
      adapterManifestEmpty: 'manifest سفارشی ثبت نشده است.',
      adapterManifestInvalid: 'manifest نامعتبر است یا parser داخلی پشتیبانی نمی‌شود.',
      adapterManifestAdded: 'manifest واردسازی ثبت شد.',
      adapterManifestExists: 'این شناسهٔ manifest از قبل ثبت شده است.',
      dataSettings: 'داده و بکاپ',
      dataNote: 'پشتیبان شامل تنظیمات و علاقه‌مندی‌هاست؛ تاریخچهٔ کانال‌های اخیر و عادت تماشا فقط با تأیید جداگانه افزوده می‌شود. URL پلی‌لیست ممکن است در فایل باشد؛ خروجی JSON رمزگذاری نشده است.',
      exportData: 'خروجی JSON',
      importData: 'ورود JSON',
      customSourcesCount: 'منابع سفارشی',
      updateSection: 'آپدیت برنامه',
      currentVersion: 'نسخه فعلی',
      updateNotChecked: 'هنوز بررسی نشده.',
      checkUpdate: 'بررسی آپدیت',
      downloadUpdate: 'دانلود آپدیت',
      checkingUpdate: 'در حال بررسی...',
      updateAvailable: 'نسخهٔ جدید موجود است',
      updateUpToDate: 'نسخهٔ شما به‌روز است.',
      updateFailed: 'بررسی آپدیت ناموفق بود.',
      downloadingUpdate: 'دانلود و بررسی checksum...',
      updateVerified: 'بررسی SHA-256 موفق شد؛ تأیید اجرا در پنجرهٔ ویندوز.',
      updateProgress: 'پیشرفت دانلود',
      onboardingTitle: 'به 4Kings TV خوش آمدید',
      onboardingSubtitle: 'چند گزینهٔ شروع را انتخاب کنید؛ بعداً هم از تنظیمات قابل تغییرند.',
      onboardingLanguage: 'زبان برنامه',
      onboardingPlaylist: 'پلی‌لیست آغازین',
      onboardingResourceSaver: 'حالت کم‌مصرف (کیفیت HLS حداکثر 720p)',
      onboardingStart: 'شروع تماشا',
      onboardingSkip: 'فعلاً رد کردن',
      loadLocalEpg: 'بارگذاری XMLTV محلی',
      profilesHint: 'هر پروفایل پلی‌لیست، علاقه‌مندی‌ها و تنظیمات مستقل دارد.',
      quality: 'کیفیت',
      audioTrack: 'صدا',
      audioOnly: 'فقط صدا',
      alwaysOnTop: 'همیشه رو',
      miniPlayer: 'مینی',
      channelInfo: 'اطلاعات کانال',
      showChannelDetails: 'نمایش اطلاعات کانال و میرورها',
      healthCheck: 'تست لینک‌ها',
      group: 'گروه',
      qualityLabel: 'کیفیت',
      mirrors: 'آینه‌ها',
      format: 'فرمت',
      sortDefault: 'مرتب‌سازی: پیش‌فرض',
      sortName: 'نام',
      sortGroup: 'گروه',
      sortQuality: 'کیفیت',
      openInVlc: 'باز کردن در VLC',
      deleteSource: 'حذف',
      noCustomSources: 'منبع سفارشی ندارد.',
      exported: 'خروجی گرفته شد',
      imported: 'داده‌ها وارد شد',
      importFailed: 'ورود فایل ناموفق بود',
      diagnostics: 'عیب‌یابی',
      resourceUsageTitle: 'مصرف منابع برنامه',
      resourceUsageHint: 'اندازه‌گیری محلی فرایندهای همین برنامه؛ فقط هنگام بازبودن این صفحه تازه می‌شود.',
      resourceCpu: 'CPU برنامه',
      resourceRam: 'RAM برنامه',
      resourceProcesses: 'فرایندها',
      resourceIdleLabel: 'میانگین بیکار',
      resourcePlaybackLabel: 'میانگین پخش',
      adaptiveQuality: 'کیفیت تطبیقی',
      adaptiveQualityDesc: 'در حالت Auto، افت فریم و فشار CPU/RAM را می‌سنجد و کیفیت را تدریجی تنظیم می‌کند.',
      viewMode: 'حالت نمایش',
      antiLagMode: 'حالت هوشمند ضد لگ',
      dscpWmm: 'اولویت ویدیو در Wi-Fi (DSCP/WMM)',
      wifiPerfLock: 'قفل کارایی Wi-Fi حین پخش',
      pauseBgDuringPlayback: 'محدودسازی دانلودهای داخلی حین پخش',
      smartMirrorQos: 'انتخاب خودکار سریع‌ترین میرور (QoS)',
      preferIpv4: 'ترجیح IPv4 در DNS',
      timeshiftMode: 'بافر بازگشت پخش',
      timeshiftRamOption: 'بافر RAM (تا ۶۰ ثانیه؛ حالت کم‌مصرف ۱۵ ثانیه)',
      timeshiftOffOption: 'خاموش (کمترین مصرف حافظه)',
      timeshiftMemoryNote: 'بافر HLS در حافظهٔ RAM نگه‌داری می‌شود؛ حالت دیسک وجود ندارد. حالت کم‌مصرف به‌طور پیش‌فرض روشن است و کیفیت HLS را حداکثر به 720p محدود می‌کند.',
      batterySaverDesc: 'به‌طور پیش‌فرض روشن است: بافر پخش را کوچک و کیفیت HLS را حداکثر 720p می‌کند؛ برای کیفیت کامل خاموشش کنید.',
      refreshChannels: 'بروزرسانی شبکه‌ها از مخزن',
      testRepository: 'آزمون اتصال به مخزن',
      showBuildChanges: 'نمایش تغییرات آخرین بیلد',
      buildChangesTitle: 'تغییرات آخرین بیلد',
      radioMode: 'رادیو / فقط صدا',

      showChannelNumbers: 'نمایش شماره کانال',
      onlyWithEpg: 'فقط کانال‌های دارای EPG',
      onlyEpg: 'فقط EPG',
      onlyBackup: 'فقط بکاپ',
      hideGeoBlocked: 'پنهان کردن کانال‌های Geo-block',
      hideGeo: 'حذف Geo',
      epgOffset: 'افست EPG (دقیقه)',
      maxQuality: 'حداکثر کیفیت',
      playerMoreOptions: 'تنظیمات و ابزارهای بیشتر',
      playerMoreOptionsHint: 'کیفیت، تصویر، صدا و ابزارها',
      playerQualityEngineGroup: 'کیفیت و موتور پخش',
      playerDisplayGroup: 'نمایش تصویر',
      playerTracksGroup: 'صدا و زیرنویس',
      playerToolsGroup: 'ابزارهای کانال',
      playerDiagnosticsGroup: 'وضعیت و آمار پخش',
      weakNetworkMode: 'حالت اینترنت ضعیف',
      batterySaverMode: 'صرفه‌جویی باتری/منابع',
      preferredAudioLang: 'زبان پیش‌فرض صدا',
      audioChannelPreferenceNote: 'انتخاب ترک صدا هنگام پخش برای همان کانال ذخیره می‌شود؛ «پیش‌فرض» به زبان سراسری برمی‌گردد.',
      videoFit: 'نحوهٔ نمایش تصویر',
      videoFitDefault: 'پیش‌فرض نمایش',
      videoFitContain: 'کامل (بدون برش)',
      videoFitCover: 'پر کردن (با برش)',
      videoFitFill: 'کشیدن تصویر',
      videoFitChannelDefault: 'پیش‌فرض سراسری',
      videoFitNote: 'انتخاب نحوهٔ نمایش در کنترل پخش فقط برای همان کانال ذخیره می‌شود.',
      defaultVolume: 'حجم صدای پیش‌فرض',
      channelVolumeNote: 'تغییر صدا هنگام پخش برای همان کانال ذخیره می‌شود؛ برای حذف آن و استفاده از پیش‌فرض، دکمهٔ بازنشانی کنار نوار صدا را بزنید.',
      resetChannelVolume: 'بازنشانی صدای کانال',
      channelPlaybackEngine: 'موتور این کانال',
      channelEngineDefault: 'پیش‌فرض سراسری',
      channelEngineAuto: 'خودکار',
      channelEngineLibVlc: 'libVLC',
      channelEngineBrowser: 'مرورگر (HLS.js / HTML5)',
      channelEngineNote: 'موتور دلخواه را از کنترل پخش انتخاب کنید؛ این override فقط برای کانال جاری ذخیره می‌شود و انتخاب موتور را دوباره اجرا می‌کند.',
      preferredSubtitleLang: 'زبان پیش‌فرض زیرنویس',
      subtitleTrack: 'زیرنویس',
      subtitleOff: 'خاموش',
      subtitleDefault: 'استفاده از زبان پیش‌فرض',
      subtitleSize: 'اندازهٔ زیرنویس',
      subtitleSizeSmall: 'کوچک',
      subtitleSizeNormal: 'معمولی',
      subtitleSizeLarge: 'بزرگ',
      subtitleDelay: 'تأخیر زیرنویس',
      subtitleDelayNote: 'از ۵ ثانیه زودتر تا ۵ ثانیه دیرتر؛ فقط cueهای قابل‌ویرایش اعمال می‌شوند.',
      channelSubtitleDelay: 'تأخیر زیرنویس این کانال',
      channelSubtitleDelayNote: 'این مقدار فقط برای کانال جاری ذخیره می‌شود؛ «بازنشانی» از مقدار پیش‌فرض استفاده می‌کند.',
      resetChannelSubtitleDelay: 'بازنشانی تأخیر کانال',
      channelSubtitleSize: 'اندازهٔ زیرنویس این کانال',
      channelSubtitleSizeDefault: 'استفاده از اندازهٔ پیش‌فرض',
      loadLocalSubtitle: 'زیرنویس محلی',
      externalSubtitleLoaded: 'زیرنویس محلی بارگذاری شد',
      externalSubtitleNeedPlayback: 'ابتدا یک کانال را با موتور HLS.js یا پخش بومی اجرا کنید.',
      externalSubtitleInvalid: 'فایل زیرنویس معتبر نیست یا قالب آن پشتیبانی نمی‌شود',
      externalSubtitleTooLarge: 'حجم فایل زیرنویس باید حداکثر ۴ مگابایت باشد',
      externalSubtitleReadFailed: 'خواندن فایل زیرنویس ناموفق بود',
      exportFavoritesM3u: 'خروجی علاقه‌مندی‌ها M3U',
      favoritesM3uExportEmpty: 'هیچ علاقه‌مندی با نشانی پخش معتبر برای خروجی یافت نشد.',
      favoritesM3uExportDone: 'فایل M3U علاقه‌مندی‌ها دانلود شد',
      exportFavoritesShared: 'خروجی علاقه‌مندی‌ها JSON (اندروید)',
      favoritesSharedExportEmpty: 'هنوز علاقه‌مندی‌ای برای خروجی مشترک ثبت نشده است.',
      favoritesSharedExportDone: 'فایل مشترک علاقه‌مندی‌ها دانلود شد؛ در اندروید از «بازیابی JSON» وارد کنید',
      favoritesSharedImportConfirm: 'فایل مشترک علاقه‌مندی‌ها (اندروید ↔ ویندوز): {count} کلید. علاقه‌مندی‌های فعلی حفظ و فقط موارد جدید اضافه می‌شوند. ادامه می‌دهید؟',
      favoritesSharedImportDone: '{added} علاقه‌مندی جدید وارد شد ({known} کانال در فهرست فعلی شناسایی شد)',
      favoritesSharedImportNone: 'همهٔ علاقه‌مندی‌های این فایل از قبل موجود بودند',
      exportFavoritesM3uNote: 'برای هر کانال نخستین نشانی پخش معتبر صادر می‌شود؛ هدرهایی که خودتان وارد کرده‌اید در فایل نیستند.',
      keyboardHelpButton: 'میانبرها',
      keyboardShortcutsTitle: 'میانبرهای صفحه‌کلید',
      keyboardShortcutsDescription: 'برای نمایش این راهنما، کلید ? را بزنید. میانبرها هنگام تایپ در ورودی‌ها غیرفعال‌اند.',
      keyboardShortcutCaptureHint: 'برای تغییر، روی یک کلید کلیک کنید؛ فقط حروف و Space پذیرفته می‌شوند. با Esc لغو کنید.',
      keyboardShortcutRecording: 'کلید تازه را فشار دهید… (Esc برای لغو)',
      keyboardShortcutSaved: 'میانبر ذخیره شد',
      keyboardShortcutUnsupportedKey: 'فقط کلیدهای حروف A تا Z یا Space را انتخاب کنید.',
      resetKeyboardShortcuts: 'بازنشانی میانبرها',
      keyboardShortcutsReset: 'میانبرها بازنشانی شدند',
      shortcutPlayPause: 'پخش / مکث',
      shortcutVolume: 'کم‌وزیاد کردن صدا',
      shortcutSeek: 'حرکت در پخش',
      shortcutMute: 'بی‌صدا',
      shortcutFullscreen: 'تمام‌صفحه',
      shortcutNext: 'کانال بعدی',
      shortcutPrevious: 'کانال قبلی',
      shortcutRetry: 'تلاش دوباره / آینه بعدی',
      shortcutStop: 'توقف',
      shortcutFavorite: 'علاقه‌مندی',
      shortcutMiniPlayer: 'مینی‌پلیر',
      shortcutAlwaysOnTop: 'همیشه در بالا',
      shortcutSearch: 'جست‌وجو',
      shortcutOpenVlc: 'باز کردن در VLC',
      shortcutHelp: 'نمایش این راهنما',
      shortcutClose: 'بستن پنجره / مینی‌پلیر',
      shortcutChannelNumber: 'رفتن به شماره کانال',
      shortcutPlaySelected: 'پخش کانال انتخاب‌شده',
      parentalProfile: 'قفل والدین / پروفایل',
      parentalDesc: 'PIN، حالت کودک، پروفایل، یادآورها',
      parentalControls: 'کنترل والدین',
      kidsMode: 'حالت کودک',
      parentalEnabled: 'فعال‌سازی قفل والدین',
      parentalPin: 'PIN چهاررقمی',
      setPin: 'ثبت/تغییر PIN',
      unlockParental: 'باز کردن قفل',
      clearPin: 'حذف PIN',
      profilesTitle: 'پروفایل‌ها',
      activeProfile: 'پروفایل فعال',
      addProfile: 'افزودن پروفایل',
      renameProfile: 'تغییر نام',
      deleteProfile: 'حذف پروفایل',
      keywordAlerts: 'هشدار کلیدواژه',
      keywordAlertsInput: 'کلیدواژه‌ها (با کاما)',
      saveKeywords: 'ذخیره کلیدواژه‌ها',
      remindersTitle: 'یادآورها',
      reminderLeadTime: 'زمان هشدار پیش از شروع برنامه',
      reminderLead30s: '۳۰ ثانیه',
      reminderLead1m: '۱ دقیقه',
      reminderLead5m: '۵ دقیقه',
      reminderLead10m: '۱۰ دقیقه',
      reminderLead15m: '۱۵ دقیقه',
      reminderLead30m: '۳۰ دقیقه',
      reminderSnooze5m: 'تعویق ۵ دقیقه',
      reminderSnooze10m: 'تعویق ۱۰ دقیقه',
      reminderSnooze15m: 'تعویق ۱۵ دقیقه',
      reminderSnoozedUntil: 'تعویق تا',
      reminderLeadNote: 'اعلان برنامه فقط وقتی برنامه باز است بررسی می‌شود؛ فایل ICS می‌تواند اعلان تقویم جداگانه بسازد.',
      exportRemindersIcs: 'خروجی تقویم (.ics)',
      remindersIcsDone: 'یادآورها به فایل تقویم صادر شد',
      remindersIcsEmpty: 'یادآور معتبری برای خروجی وجود ندارد.',
      clearReminders: 'پاک کردن یادآورها',
      epgGuide: 'راهنمای EPG',
      epgGuideTitle: 'راهنمای برنامه (EPG)',
      epgGuideScopeFiltered: 'کانال‌های فیلترشده',
      epgGuideScopeSelected: 'فقط کانال انتخاب‌شده',
      epgSearchPlaceholder: 'جستجو در برنامه یا کانال…',
      nowOnly: 'فقط در حال پخش',
      epgGuideNoResults: 'برنامه‌ای مطابق جستجو پیدا نشد.',
      favoritesOnly: 'علاقه‌مندی‌ها',
      enableNotifications: 'فعال‌سازی اعلان‌های دسکتاپ',
      notificationsGranted: 'اعلان‌های دسکتاپ فعال‌اند.',
      notificationsDenied: 'اعلان‌ها مسدود شده‌اند؛ دسترسی را در تنظیمات Windows فعال کنید.',
      notificationsUnsupported: 'اعلان دسکتاپ در این سیستم پشتیبانی نمی‌شود.',
      notificationsDefault: 'برای دریافت یادآورها، اعلان‌ها را فعال کنید.',
      numberJump: 'شماره کانال',
      close: 'بستن',
      settingsTitle: 'تنظیمات',
      settingsSub: 'تغییرات را بررسی کنید و سپس روی «اعمال تنظیمات» بزنید.',
      settingsGroupGeneral: 'عمومی',
      settingsGroupData: 'داده',
      settingsGroupSystem: 'سیستم',
      appearanceDesc: 'تم، فونت، زبان',
      playbackDesc: 'بافر، Failover، پخش',
      syncDesc: 'رفرش، کش، متادیتا',
      sourcesBackup: 'منابع و بکاپ',
      sourcesDesc: 'M3U، JSON، کانال‌های پنهان',
      updateDesc: 'نسخه و دانلود',
      diagnosticsDesc: 'لاگ و گزارش',
      aboutDesc: 'اطلاعات برنامه',
      appearancePanelSub: 'ظاهر برنامه را شخصی‌سازی کنید.',
      playbackPanelSub: 'تنظیمات پخش، بافر و رفتار خطا.',
      syncPanelSub: 'رفرش خودکار، کش و وضعیت همگام‌سازی.',
      sourcesPanelSub: 'منابع M3U سفارشی، بکاپ JSON و کانال‌های پنهان.',
      updatePanelSub: 'نسخهٔ فعلی را بررسی کنید و نسخهٔ جدید را دانلود کنید.',
      applySettings: 'اعمال تنظیمات',
      preview: 'پیش‌نمایش',
      previewHint: 'تغییرات تم/فونت/اکسنت را اعمال کنید تا روی کل برنامه اثر بگذارد.',
      previewLive: 'در حال پخش',
      previewChannel: 'نمونهٔ کانال',
      previewChannelMeta: 'زنده · HD',
      previewTagOne: 'ورزش',
      previewTagTwo: 'علاقه‌مندی',
      refreshEpg: 'بروزرسانی EPG',
      epgNow: 'EPG / الان',
      clearFavorites: 'پاک کردن علاقه‌مندی‌ها',
      clearRecent: 'پاک کردن اخیر',
      unhideAll: 'نمایش همهٔ کانال‌های پنهان',
      cacheCleared: 'کش پاک شد',
      ok: 'تأیید',
      showHidden: 'نمایش کانال‌های پنهان',
      customSources: 'منابع سفارشی',
      resumed: 'ادامهٔ آخرین پخش',
      addXtream: 'افزودن حساب Xtream',
      xtreamTitle: 'افزودن حساب Xtream',
      xtreamSub: 'سرور، نام کاربری و رمز عبوری که فروشندهٔ اشتراک IPTV داده را وارد کنید.',
      xtreamServer: 'آدرس سرور',
      xtreamUsername: 'نام کاربری',
      xtreamPassword: 'رمز عبور',
      xtreamNameOptional: 'نام نمایشی (اختیاری)',
      xtreamTesting: 'در حال بررسی اتصال…',
      xtreamAdded: 'حساب Xtream اضافه شد.',
      xtreamUpdated: 'اطلاعات حساب Xtream به‌روز شد.',
      xtreamAccounts: 'حساب‌های Xtream',
      xtreamNoAccounts: 'هنوز حسابی اضافه نشده است.',
      xtreamRefreshing: 'در حال دریافت فهرست تازه از سرور…',
      vodOpen: 'فیلم و سریال',
      vodTitle: 'فیلم و سریال (Xtream)',
      vodMovies: 'فیلم‌ها',
      vodSeries: 'سریال‌ها',
      vodEmpty: 'موردی پیدا نشد.',
      vodLoading: 'در حال دریافت کتابخانه…',
      vodAllCategories: 'همهٔ دسته‌ها',
      vodShowMore: 'نمایش بیشتر',
      vodResume: 'ادامهٔ تماشا',
      vodSeason: 'فصل',
      vodBack: 'بازگشت',
      vodClose: 'بستن',
      vodLoadFailed: 'دریافت کتابخانه ناموفق بود.',
      vodNotAvailable: 'ابتدا از دکمهٔ «افزودن حساب Xtream» حساب خود را اضافه کنید.',
      globalSearch: 'جست‌وجوی همه‌جا',
      globalSearchTitle: 'جست‌وجوی سراسری',
      globalSearchHint: 'حداقل دو حرف بنویسید؛ کانال، فیلم و سریال با هم جست‌وجو می‌شوند.',
      globalSearchNoResults: 'نتیجه‌ای پیدا نشد.',
      globalSearchChannels: 'کانال‌ها',
      globalSearchClose: 'بستن',
      catchupTitle: 'تماشای برنامه‌های گذشته (آرشیو)',
      recordingNoChannel: 'اول کانالی را انتخاب کنید.',
      recordingsTitle: 'ضبط',
      recordingsHint: 'ضبط مستقل از پخش در پوشهٔ Videos\\4KingsTV-Recordings ذخیره می‌شود. با ⏺ روی پخش‌کننده شروع و متوقف می‌شود؛ در فهرست یادآورها هم می‌توانید «ضبط» را روشن کنید تا کل برنامه خودکار ضبط شود. حداکثر ۴ ساعت یا ۸ گیگابایت برای هر ضبط.',
      openRecordingsFolder: 'باز کردن پوشهٔ ضبط‌ها',
      reminderRecordOff: '⏺ ضبط',
      reminderRecordOn: '⏺ در حال ضبط خودکار',
      reminderRecordTitle: 'در زمان پخش برنامه، به‌صورت خودکار ضبط شود',
    },
    en: {
      library: 'Library',
      home: 'Home',
      favorites: 'Favorites',
      recent: 'Recent',
      playlists: 'Playlists',
      openFile: 'Open M3U file',
      addUrl: 'Add M3U URL',
      ready: 'Ready',
      reload: 'Reload',
      all: 'All',
      channels: 'channels',
      searchPlaceholder: 'Search channels...',
      showSmartHome: 'Show recommendations',
      hideSmartHome: 'Hide recommendations',
      selectChannel: 'Select a channel',
      selectChannelSub: 'Click a channel from the list to start playback',
      notPlayedYet: 'No channel playing yet',
      noChannelFound: 'No channels found',
      noChannelFoundSub: 'Pick a playlist or change your search.',
      loadingPlaylist: 'Loading playlist...',
      loadingPlaylistSub: 'Please wait',
      loadingFailed: 'Failed to load playlist',
      loadingFailedSub: 'Check your connection or the URL and try again.',
      retry: 'Retry',
      aboutApp: 'About this app',
      aboutText: '4Kings TV Desktop is a desktop player for IPTV playlists. It can load the project playlist or an M3U file/URL you provide. The app does not own or host channels or streams and cannot guarantee third-party availability or quality. Link checks run only when you ask; CORS or network restrictions may make results inconclusive. Settings and recommendations stay on this device. JSON exports are unencrypted; encrypted portable transfer requires a separate passphrase. Use only sources you are authorized to access.',
      live: 'LIVE',
      copyLink: 'Copy link',
      openInBrowser: 'Open in browser',
      streamHeaders: 'Playback headers',
      streamHeadersTitle: 'Playback header settings',
      streamHeadersSafety: 'Settings are saved for this URL on this device without encryption and are not included in backups. Headers go only to this channel’s source/mirror hosts; a different CDN host deliberately receives none. Do not enter passwords, cookies, or Authorization values. Origin is not supported by libVLC.',
      headerUserAgent: 'User-Agent',
      headerReferer: 'Referer',
      headerOrigin: 'Origin',
      headerReset: 'Restore playlist headers',
      headerSave: 'Save',
      headerSaved: 'Headers saved. Active playback restarts to apply them.',
      headerInvalid: 'Referer or Origin must be a valid HTTP/HTTPS URL.',
      headerNoStream: 'Select a channel or playback source first.',
      addM3uTitle: 'Add M3U URL',
      addM3uSub: 'Enter a direct URL to an .m3u or .m3u8 playlist.',
      nameOptional: 'Name (optional)',
      playlistUrl: 'Playlist URL',
      cancel: 'Cancel',
      add: 'Add',
      mainPacks: 'Main',
      profilePacks: 'Profiles',
      categoryPacks: 'Categories',
      regionalPacks: 'Regional',
      customPacks: 'Custom sources',
      linkCopied: 'Link copied',
      noLink: 'No link to copy',
      favAdded: 'Added to favorites',
      favRemoved: 'Removed from favorites',
      mirror: 'Mirror',
      source: 'Source',
      playing: 'Playing',
      stopped: 'Stopped',
      error: 'Error',
      noStream: 'No stream URL to play',
      tryingMirror: 'Trying next mirror...',
      allMirrorsFailed: 'All mirrors failed for this channel',
      fileLoaded: 'File loaded',
      invalidPlaylistFile: 'This file is not a valid M3U playlist with supported channel entries.',
      epgImportFailed: 'The new EPG was not loaded; previous guide data was kept.',
      urlAdded: 'URL added',
      invalidUrl: 'Invalid URL',
      desktopPlayer: 'Desktop player',
      customSource: 'Custom source',
      favoritesEmpty: 'No favorite channels yet.',
      recentEmpty: 'No channels played yet.',
      nowPlaying: 'Now playing',
      remove: 'Remove',
      openRepo: 'GitHub',
      releases: 'Releases',
      channelWord: 'channels',
      officialRepo: 'Official 4Kings IPTV repository',
      settings: 'Settings',
      appearance: 'Appearance',
      theme: 'Theme',
      accent: 'Accent color',
      fontSize: 'Font size',
      compactMode: 'Compact mode',
      playbackSettings: 'Playback',
      playbackEngine: 'Playback engine',
      statsActiveEngine: 'Active engine',
      statsResolution: 'Resolution',
      statsBitrate: 'Declared bitrate',
      statsBufferAhead: 'Buffer ahead',
      bufferMeterScaleNote: 'Fixed visual scale from zero to 30 seconds; not a network quality score.',
      statsLiveLatency: 'Live latency',
      statsCodec: 'Codec',
      statsDroppedFrames: 'Dropped frames',
      statsUnknown: 'Unknown',
      statsPausedLastSample: 'Paused — last sample',
      statsEndedLastSample: 'Playback ended — last sample',
      bufferAdviceNonHls: 'A stall was recorded, but this engine does not use the HLS buffer profile; no profile change is suggested.',
      bufferAdviceUnknown: 'A stall was recorded, but reliable buffer data was unavailable; no recommendation was made.',
      bufferAdviceAvailable: 'Forward buffer was available during the stall; changing the buffer profile is not suggested.',
      bufferAdviceConstrained: 'Forward buffer was low during a stall, but low-latency, low-data, or battery-saver settings constrain it; this observation alone does not identify the cause.',
      bufferAdviceTryLarger: 'Forward buffer was low during a stall. You can try the “{profile}” profile on the next playback; this is guidance, not a definitive network diagnosis.',
      bufferAdviceAtMaximum: 'Forward buffer was low during a stall, but the largest profile is already selected. This observation alone does not identify the cause.',
      bufferProfileLow: 'Low latency',
      bufferProfileMedium: 'Balanced',
      bufferProfileHigh: 'Stable',
      playbackSessionSummary: 'This playback session summary',
      sessionPlayingTime: 'Playing time',
      sessionStallCount: 'Buffer stalls',
      sessionStallDuration: 'Stall duration',
      sessionEngineBreakdown: 'Time by engine',
      engineHtml5Native: 'HTML5 native',
      engineLibVlc: 'Embedded libVLC',
      engineLibVlcFailed: 'libVLC failed',
      enginePlaybackFailed: 'Playback failed',
      engineStopped: 'Stopped',
      engineNotStarted: 'Not started',
      playbackEngineDesc: 'Applied when playback starts; automatic mode uses bounded recovery and no background probes.',
      bufferProfile: 'Buffer profile',
      bufferProfileDesc: 'Low latency keeps a shorter buffer; Stable uses a larger buffer and may start later. HLS.js only; applies on next playback.',
      checkCodecSupport: 'Check local codec support',
      codecSupportNote: 'Checks only capabilities reported by this device; no stream or network URL is tested. Reported support does not guarantee every file will play.',
      codecSupportNotChecked: 'Codec report has not been run.',
      codecSupportChecking: 'Checking local codec capabilities…',
      codecSupportFailed: 'The codec capability report could not be completed on this device.',
      codecMse: 'MSE',
      codecHtml5: 'HTML5',
      codecMediaCapabilities: 'MediaCapabilities',
      codecSupported: 'Supported',
      codecPossible: 'Possible',
      codecUnsupported: 'Not reported supported',
      codecUnknown: 'Unknown',
      codecSmooth: 'Smooth',
      codecPowerEfficient: 'Power-efficient',
      codecCurrentStream: 'Codec reported for current stream',
      codecLocalMatch: 'Compared with local device report',
      codecFamilyMatchNote: 'Matched by codec family only; the exact profile/level is not guaranteed.',
      codecFamilyUnrecognized: 'Codec family was not recognized.',
      codecNoCurrentCodec: 'The active engine has not reported a codec.',
      autoFailover: 'Smart playback recovery',
      resumeLast: 'Resume last channel',
      lowDataMode: 'Low data mode',
      syncSettings: 'Playlists & Sync',
      autoRefresh: 'Auto refresh',
      playlistChangeNotifications: 'Playlist change summary',
      playlistChangeNotificationsDesc: 'Show added, removed, and changed channel counts after a fresh playlist is fetched.',
      lastSync: 'Last sync',
      repoSource: 'Project source',
      syncNow: 'Sync now',
      clearCache: 'Clear cache',
      importAdapters: 'Import adapters',
      importAdaptersNote: 'Data-only manifests for built-in M3U/XMLTV parsers; no code is executed.',
      addImportAdapter: 'Add JSON manifest',
      adapterManifestEmpty: 'No custom manifests registered.',
      adapterManifestInvalid: 'Invalid manifest or unsupported built-in parser.',
      adapterManifestAdded: 'Import manifest registered.',
      adapterManifestExists: 'That manifest ID is already registered.',
      dataSettings: 'Data & Backup',
      dataNote: 'Backups include settings and favorites; recent-channel history and viewing habits are added only after separate confirmation. Playlist URLs may be included. JSON exports are unencrypted.',
      exportData: 'Export JSON',
      importData: 'Import JSON',
      customSourcesCount: 'Custom sources',
      updateSection: 'App update',
      currentVersion: 'Current version',
      updateNotChecked: 'Not checked yet.',
      checkUpdate: 'Check for updates',
      downloadUpdate: 'Download update',
      checkingUpdate: 'Checking...',
      updateAvailable: 'A new version is available',
      updateUpToDate: 'You are up to date.',
      updateFailed: 'Update check failed.',
      downloadingUpdate: 'Downloading and verifying checksum...',
      updateVerified: 'SHA-256 verified; approve the installer in the Windows prompt.',
      updateProgress: 'Download progress',
      onboardingTitle: 'Welcome to 4Kings TV',
      onboardingSubtitle: 'Choose a few startup options. You can change them later in Settings.',
      onboardingLanguage: 'App language',
      onboardingPlaylist: 'Start with playlist',
      onboardingResourceSaver: 'Resource Saver (HLS capped at 720p)',
      onboardingStart: 'Start watching',
      onboardingSkip: 'Skip for now',
      loadLocalEpg: 'Load local XMLTV',
      profilesHint: 'Each profile keeps its playlist, favorites, and settings separate.',
      quality: 'Quality',
      audioTrack: 'Audio',
      audioOnly: 'Audio only',
      alwaysOnTop: 'Always on top',
      miniPlayer: 'Mini',
      channelInfo: 'Channel info',
      showChannelDetails: 'Show channel details and mirrors',
      healthCheck: 'Test links',
      group: 'Group',
      qualityLabel: 'Quality',
      mirrors: 'Mirrors',
      format: 'Format',
      sortDefault: 'Sort: Default',
      sortName: 'Name',
      sortGroup: 'Group',
      sortQuality: 'Quality',
      openInVlc: 'Open in VLC',
      deleteSource: 'Delete',
      noCustomSources: 'No custom sources.',
      exported: 'Exported',
      imported: 'Data imported',
      importFailed: 'Import failed',
      diagnostics: 'Diagnostics',
      resourceUsageTitle: 'Application resource use',
      resourceUsageHint: 'Local process measurements; refreshes only while this panel is open.',
      resourceCpu: 'App CPU',
      resourceRam: 'App RAM',
      resourceProcesses: 'Processes',
      resourceIdleLabel: 'Idle average',
      resourcePlaybackLabel: 'Playback average',
      adaptiveQuality: 'Adaptive quality',
      adaptiveQualityDesc: 'In Auto mode, watches dropped frames and CPU/RAM pressure, then adjusts quality gradually.',
      viewMode: 'View mode',
      antiLagMode: 'Smart anti-lag mode',
      dscpWmm: 'Video priority on Wi-Fi (DSCP/WMM)',
      wifiPerfLock: 'Wi-Fi performance lock during playback',
      pauseBgDuringPlayback: 'Limit background downloads during playback',
      smartMirrorQos: 'Auto-pick fastest mirror (QoS)',
      preferIpv4: 'Prefer IPv4 in DNS',
      timeshiftMode: 'Playback rewind buffer',
      timeshiftRamOption: 'RAM rewind buffer (up to 60 sec; 15 sec in saver mode)',
      timeshiftOffOption: 'Off (lowest memory use)',
      timeshiftMemoryNote: 'HLS keeps this back-buffer in RAM; it is not disk storage. Resource Saver is on by default and caps HLS at 720p.',
      batterySaverDesc: 'On by default: reduces playback buffers and caps HLS at 720p. Turn it off to restore full quality.',
      refreshChannels: 'Refresh channels from repo',
      testRepository: 'Test repository connection',
      showBuildChanges: 'Show latest build changes',
      buildChangesTitle: 'Latest build changes',
      radioMode: 'Radio / Audio only',

      showChannelNumbers: 'Show channel numbers',
      onlyWithEpg: 'Only channels with EPG',
      onlyEpg: 'EPG only',
      onlyBackup: 'Backup only',
      hideGeoBlocked: 'Hide geo-blocked channels',
      hideGeo: 'Hide Geo',
      epgOffset: 'EPG offset (minutes)',
      maxQuality: 'Max quality',
      playerMoreOptions: 'More playback options',
      playerMoreOptionsHint: 'Quality, display, audio, and tools',
      playerQualityEngineGroup: 'Quality and playback engine',
      playerDisplayGroup: 'Video display',
      playerTracksGroup: 'Audio and subtitles',
      playerToolsGroup: 'Channel tools',
      playerDiagnosticsGroup: 'Playback status and stats',
      weakNetworkMode: 'Weak network mode',
      batterySaverMode: 'Battery/resource saver',
      preferredAudioLang: 'Preferred audio language',
      audioChannelPreferenceNote: 'Audio track choices made during playback are saved for that channel. “Default” returns to the global language preference.',
      videoFit: 'Video fit',
      videoFitDefault: 'Default video fit',
      videoFitContain: 'Contain (no crop)',
      videoFitCover: 'Cover (crop)',
      videoFitFill: 'Stretch',
      videoFitChannelDefault: 'Use global default',
      videoFitNote: 'A fit choice made in the playback controls is saved for that channel only.',
      defaultVolume: 'Default volume',
      channelVolumeNote: 'Volume changes during playback are remembered for that channel. Use the reset button beside the volume slider to return it to the default.',
      resetChannelVolume: 'Reset channel volume',
      channelPlaybackEngine: 'Channel engine',
      channelEngineDefault: 'Global default',
      channelEngineAuto: 'Automatic',
      channelEngineLibVlc: 'libVLC',
      channelEngineBrowser: 'Browser (HLS.js / HTML5)',
      channelEngineNote: 'Choose an engine in the playback controls to save an override for the current channel; changing it restarts playback.',
      preferredSubtitleLang: 'Preferred subtitle language',
      subtitleTrack: 'Subtitles',
      subtitleOff: 'Off',
      subtitleDefault: 'Use default language',
      subtitleSize: 'Subtitle size',
      subtitleSizeSmall: 'Small',
      subtitleSizeNormal: 'Normal',
      subtitleSizeLarge: 'Large',
      subtitleDelay: 'Subtitle delay',
      subtitleDelayNote: 'From 5 seconds early to 5 seconds late; only editable cues can be shifted.',
      channelSubtitleDelay: 'This channel subtitle delay',
      channelSubtitleDelayNote: 'Saved for the current channel only; reset returns to the global default.',
      resetChannelSubtitleDelay: 'Reset channel delay',
      channelSubtitleSize: 'This channel subtitle size',
      channelSubtitleSizeDefault: 'Use default size',
      loadLocalSubtitle: 'Load local subtitle',
      externalSubtitleLoaded: 'Local subtitle loaded',
      externalSubtitleNeedPlayback: 'Start a channel with HLS.js or native playback first.',
      externalSubtitleInvalid: 'Subtitle file is invalid or its format is unsupported',
      externalSubtitleTooLarge: 'Subtitle files must be 4 MB or smaller',
      externalSubtitleReadFailed: 'Could not read the subtitle file',
      exportFavoritesM3u: 'Export favorites as M3U',
      favoritesM3uExportEmpty: 'No favorites with valid playback URLs were found to export.',
      favoritesM3uExportDone: 'Favorites M3U downloaded',
      exportFavoritesShared: 'Export favorites JSON (Android)',
      favoritesSharedExportEmpty: 'No favorites saved yet for the shared export.',
      favoritesSharedExportDone: 'Shared favorites file downloaded; import it on Android via Restore JSON',
      favoritesSharedImportConfirm: 'Shared favorites file (Android <-> Windows): {count} keys. Existing favorites are kept and only new ones are added. Continue?',
      favoritesSharedImportDone: '{added} new favorites imported ({known} channels matched the current list)',
      favoritesSharedImportNone: 'All favorites in this file already exist',
      exportFavoritesM3uNote: 'Exports the first valid playback URL per channel; headers you entered yourself are not included.',
      keyboardHelpButton: 'Shortcuts',
      keyboardShortcutsTitle: 'Keyboard shortcuts',
      keyboardShortcutsDescription: 'Press ? to open this guide. Shortcuts are disabled while typing in input fields.',
      keyboardShortcutCaptureHint: 'Click a key to change it; letters and Space are supported. Press Esc to cancel.',
      keyboardShortcutRecording: 'Press the new key… (Esc to cancel)',
      keyboardShortcutSaved: 'Shortcut saved',
      keyboardShortcutUnsupportedKey: 'Choose a letter from A to Z or Space.',
      resetKeyboardShortcuts: 'Reset shortcuts',
      keyboardShortcutsReset: 'Shortcuts reset to defaults',
      shortcutPlayPause: 'Play / pause',
      shortcutVolume: 'Adjust volume',
      shortcutSeek: 'Seek playback',
      shortcutMute: 'Mute',
      shortcutFullscreen: 'Fullscreen',
      shortcutNext: 'Next channel',
      shortcutPrevious: 'Previous channel',
      shortcutRetry: 'Retry / next mirror',
      shortcutStop: 'Stop',
      shortcutFavorite: 'Toggle favorite',
      shortcutMiniPlayer: 'Mini player',
      shortcutAlwaysOnTop: 'Always on top',
      shortcutSearch: 'Search',
      shortcutOpenVlc: 'Open in VLC',
      shortcutHelp: 'Open this guide',
      shortcutClose: 'Close dialog / mini player',
      shortcutChannelNumber: 'Jump to channel number',
      shortcutPlaySelected: 'Play selected channel',
      parentalProfile: 'Parental / Profile',
      parentalDesc: 'PIN, kids mode, profiles, reminders',
      parentalControls: 'Parental controls',
      kidsMode: 'Kids mode',
      parentalEnabled: 'Enable parental lock',
      parentalPin: '4-digit PIN',
      setPin: 'Set/change PIN',
      unlockParental: 'Unlock',
      clearPin: 'Clear PIN',
      profilesTitle: 'Profiles',
      activeProfile: 'Active profile',
      addProfile: 'Add profile',
      renameProfile: 'Rename',
      deleteProfile: 'Delete profile',
      keywordAlerts: 'Keyword alerts',
      keywordAlertsInput: 'Keywords (comma separated)',
      saveKeywords: 'Save keywords',
      remindersTitle: 'Reminders',
      reminderLeadTime: 'Alert before programme starts',
      reminderLead30s: '30 seconds',
      reminderLead1m: '1 minute',
      reminderLead5m: '5 minutes',
      reminderLead10m: '10 minutes',
      reminderLead15m: '15 minutes',
      reminderLead30m: '30 minutes',
      reminderSnooze5m: 'Snooze 5 min',
      reminderSnooze10m: 'Snooze 10 min',
      reminderSnooze15m: 'Snooze 15 min',
      reminderSnoozedUntil: 'Snoozed until',
      reminderLeadNote: 'In-app alerts are checked while the app is running; imported ICS events may notify independently through your calendar.',
      exportRemindersIcs: 'Export calendar (.ics)',
      remindersIcsDone: 'Reminders exported to a calendar file',
      remindersIcsEmpty: 'There are no valid reminders to export.',
      clearReminders: 'Clear reminders',
      epgGuide: 'EPG Guide',
      epgGuideTitle: 'Program Guide (EPG)',
      epgGuideScopeFiltered: 'Filtered channels',
      epgGuideScopeSelected: 'Selected channel only',
      epgSearchPlaceholder: 'Search programmes or channels…',
      nowOnly: 'Now only',
      epgGuideNoResults: 'No programmes match this search.',
      favoritesOnly: 'Favorites',
      enableNotifications: 'Enable desktop notifications',
      notificationsGranted: 'Desktop notifications are enabled.',
      notificationsDenied: 'Notifications are blocked; enable access in Windows settings.',
      notificationsUnsupported: 'Desktop notifications are not supported on this system.',
      notificationsDefault: 'Enable notifications to receive reminders.',
      numberJump: 'CH#',
      close: 'Close',
      settingsTitle: 'Settings',
      settingsSub: 'Review changes, then click Apply settings.',
      settingsGroupGeneral: 'GENERAL',
      settingsGroupData: 'DATA',
      settingsGroupSystem: 'SYSTEM',
      appearanceDesc: 'Theme, font, language',
      playbackDesc: 'Buffer, failover, playback',
      syncDesc: 'Refresh, cache, metadata',
      sourcesBackup: 'Sources & backup',
      sourcesDesc: 'M3U, JSON, hidden channels',
      updateDesc: 'Version & download',
      diagnosticsDesc: 'Logs & report',
      aboutDesc: 'App info',
      appearancePanelSub: 'Customize the app appearance.',
      playbackPanelSub: 'Playback, buffer, and error-handling settings.',
      syncPanelSub: 'Auto-refresh, cache, and sync status.',
      sourcesPanelSub: 'Custom M3U sources, JSON backup, and hidden channels.',
      updatePanelSub: 'Check the current version and download updates.',
      applySettings: 'Apply settings',
      preview: 'Preview',
      previewHint: 'Apply theme/font/accent changes to affect the whole app.',
      previewLive: 'ON AIR',
      previewChannel: 'Sample channel',
      previewChannelMeta: 'Live · HD',
      previewTagOne: 'Sports',
      previewTagTwo: 'Favorite',
      refreshEpg: 'Refresh EPG',
      epgNow: 'EPG / Now',
      clearFavorites: 'Clear favorites',
      clearRecent: 'Clear recent',
      unhideAll: 'Unhide all channels',
      cacheCleared: 'Cache cleared',
      ok: 'OK',
      showHidden: 'Show hidden channels',
      customSources: 'Custom sources',
      resumed: 'Resumed last playback',
      addXtream: 'Add Xtream account',
      xtreamTitle: 'Add Xtream account',
      xtreamSub: 'Enter the server, username and password your IPTV provider gave you.',
      xtreamServer: 'Server address',
      xtreamUsername: 'Username',
      xtreamPassword: 'Password',
      xtreamNameOptional: 'Display name (optional)',
      xtreamTesting: 'Checking the connection…',
      xtreamAdded: 'Xtream account added.',
      xtreamUpdated: 'Xtream account updated.',
      xtreamAccounts: 'Xtream accounts',
      xtreamNoAccounts: 'No account added yet.',
      xtreamRefreshing: 'Fetching a fresh list from the server…',
      vodOpen: 'Movies & Series',
      vodTitle: 'Movies & Series (Xtream)',
      vodMovies: 'Movies',
      vodSeries: 'Series',
      vodEmpty: 'Nothing found.',
      vodLoading: 'Loading the library…',
      vodAllCategories: 'All categories',
      vodShowMore: 'Show more',
      vodResume: 'Continue watching',
      vodSeason: 'Season',
      vodBack: 'Back',
      vodClose: 'Close',
      vodLoadFailed: 'Could not load the library.',
      vodNotAvailable: 'Add your account first, using the "Add Xtream account" button.',
      globalSearch: 'Search everywhere',
      globalSearchTitle: 'Global search',
      globalSearchHint: 'Type at least two characters; channels, movies and series are searched together.',
      globalSearchNoResults: 'Nothing found.',
      globalSearchChannels: 'Channels',
      globalSearchClose: 'Close',
      catchupTitle: 'Watch past programmes (archive)',
      recordingNoChannel: 'Select a channel first.',
      recordingsTitle: 'Recording',
      recordingsHint: 'Recordings are saved to Videos\\4KingsTV-Recordings, independent of playback. Start and stop with ⏺ on the player; reminders can be flagged to record a whole programme automatically. Each recording is capped at 4 hours or 8 GiB.',
      openRecordingsFolder: 'Open recordings folder',
      reminderRecordOff: '⏺ Record',
      reminderRecordOn: '⏺ Auto-recording',
      reminderRecordTitle: 'Record this programme automatically while it airs',
    },
  };

  // ---------------------------------------------------------------------------
  // State
  // ---------------------------------------------------------------------------
  const STORAGE_KEY = '4kings_desktop_v1';
  const state = {
    lang: 'fa',
    nav: 'home',           // home | favorites | recent | settings
    smartHomeExpanded: false, // recommendations stay out of the first-load view until requested
    activePackId: 'full',
    customSources: [],     // [{id, name, url, path?}]
    streamHeaderOverrides: {}, // local per-stream overrides keyed by a stable URL fingerprint (not a security boundary)
    channels: [],          // current loaded channels
    filteredChannels: [],
    groups: [],
    activeGroup: '__all__',
    search: '',
    favoritesOnly: false,
    selectedChannelKey: null,
    playing: {
      channelKey: null,
      sourceIndex: 0,
      activeEngine: '',
      failedSources: new Set(),
      reconnectsLeft: 0,     // retries left after a stream that was playing well dropped
      startedAt: 0,          // when the current source really started, 0 before that
      profile: '',           // playback settings the current source was started with
    },
    favorites: {},         // key -> { key, name, logoUrl, group, url, packId, sources, savedAt }
    recent: [],            // [{key,name,logoUrl,group,packId,sources,watchedAt}]
    watchHabits: {},        // local-only channel/hour counters for recommendations
    recommendationFeedback: {}, // local channel/program votes
    mirrorProfiles: {},     // local samples keyed by channel/source index; never contains URLs
    epgMappings: {},        // user-confirmed local channel key -> EPG key
    hiddenChannels: {},    // key -> true
    loading: false,
    refreshing: false,
    loadedPackId: null,
    packLoadGeneration: 0,
    playlistSync: null,
    repositoryTest: null,
    loadingError: null,
    packCache: new Map(),  // packId -> {channels, ts}
    buildMeta: null,       // {generatedAt, channels, revision}
    settings: {
      theme: 'aurora',
      accent: 'violet',
      fontSize: 'normal',
      compact: false,
      buffer: 'medium',
      autoFailover: true,
      resume: true,
      keyboardShortcuts: window.KeyboardShortcutPolicy.normalizeBindings(),
      lowData: false,
      autoRefreshHours: 24,
      notifyPlaylistChanges: true,
      recommendationFeedbackEnabled: true,
      showHidden: false,
      // Android-parity settings
      viewMode: 'list',          // list | grid | compact
      showChannelNumbers: true,
      onlyWithEpg: false,
      onlyWithBackup: false,
      hideGeoBlocked: false,
      epgOffsetMinutes: 0,
      maxQuality: 'auto',        // auto | 1080 | 720 | 480 | 360
      weakNetworkMode: false,
      batterySaver: true,
      adaptiveQuality: true,
      resourcePolicyVersion: 2,
      preferredAudioLang: '',
      audioLanguagesByChannel: {},
      videoFitMode: 'contain',
      videoFitByChannel: {},
      defaultVolume: 100,
      volumeByChannel: {},
      playbackEnginesByChannel: {},
      preferredSubtitleLang: 'off',
      subtitleLanguagesByChannel: {},
      subtitleDelayByChannel: {},
      subtitleSizesByChannel: {},
      reminderLeadSeconds: 30,
      subtitleSize: 'normal',    // small | normal | large
      subtitleDelayMs: 0,
      kidsMode: false,
      parentalEnabled: false,
      // v1.6.1+ network/stream optimization (Android parity)
      antiLagMode: false,
      dscpWmm: true,
      wifiPerfLock: false,
      pauseBgDuringPlayback: true,
      smartMirrorQos: true,
      preferIpv4: false,
      timeshiftMode: 'off', // off | ram (bounded MSE back-buffer; not disk storage)
      smartRecommendations: true,
      periodicHealthReport: false,
    },
    sortBy: 'default',
    audioOnly: false,
    alwaysOnTop: false,
    lastPlayed: null,      // {packId, channelKey}
    updateInfo: null,
    lastHealthReportAt: 0,
    lastLinkProbeDeadUrls: [],
    lastPlaylistChanges: null,
    logs: [],
    lastError: '',
    playStats: { engine: '', freshness: 'current', resolution: null, bitrate: null, buffer: null, liveLatency: null, dropped: null, codec: null },
    playbackAttempts: [], // bounded per-session stream diagnostics; never stores stream URLs
    activePlaybackAttemptId: null,
    // Android-parity state
    channelRenames: {},      // key -> custom name
    pinnedChannels: {},      // key -> true
    lockedGroups: {},        // group -> true
    lockedChannels: {},      // key -> true
    parentalPinHash: '',
    parentalPinSalt: '',
    parentalUnlocked: false,
    reminders: [],           // [{id,channelKey,channelName,title,startMs,stopMs,packId}]
    keywordAlerts: [],       // [string]
    profiles: [{ id: 'default', name: 'Default' }],
    activeProfileId: 'default',
    profileData: {},
    onboardingComplete: false,
    countryFilter: '__all__',
    qualityFilter: '__all__',
    channelHealth: {},       // key -> { status, latencyMs, checkedAt, code }
    epgOffsetMinutes: 0,
    numberJumpBuffer: '',
    numberJumpTimer: null,
    // Xtream (Xtream Codes API) accounts and on-demand playback state
    xtreamAccounts: [],          // [{id,name,server,username,password,addedAt,lastSyncAt,counts}]
    xtreamProgress: {},          // xtvod key -> {pos,dur,at,name,url,group,logoUrl} for «ادامهٔ تماشا»
    xtreamCatalogByAccount: new Map(), // accId -> {ts,live,movies,series,cats}
    xtreamSeriesInfoCache: new Map(),  // accId+seriesId -> {ts, info}
    vodResumePending: null,      // {key,pos,tries} while a VOD item is heading to its saved position
    recording: { active: false, channelKey: '', channelName: '', sourceIndex: -1, startedAt: 0, file: '', reminderId: '', kind: '' }, // session-only
  };

  // ---------------------------------------------------------------------------
  // DOM helpers
  // ---------------------------------------------------------------------------
  const $ = (id) => document.getElementById(id);
  const el = {
    html: document.documentElement,
    packList: $('packList'),
    channelList: $('channelList'),
    groupPills: $('groupPills'),
    searchInput: $('searchInput'),
    viewModeSelect: $('viewModeSelect'),
    countryFilterSelect: $('countryFilterSelect'),
    qualityFilterSelect: $('qualityFilterSelect'),
    filterOnlyEpg: $('filterOnlyEpg'),
    filterOnlyBackup: $('filterOnlyBackup'),
    filterHideGeo: $('filterHideGeo'),
    filterFavoritesOnly: $('filterFavoritesOnly'),
    epgGuideScope: $('epgGuideScope'),
    epgGuideSearch: $('epgGuideSearch'),
    epgGuideNowOnly: $('epgGuideNowOnly'),
    btnEpgGuide: $('btnEpgGuide'),
    btnCloseEpgGuide: $('btnCloseEpgGuide'),
    epgGuidePanel: $('epgGuidePanel'),
    epgGuideList: $('epgGuideList'),
    btnNumberJump: $('btnNumberJump'),
    btnToggleSmartHome: $('btnToggleSmartHome'),
    pageTitle: $('pageTitle'),
    pageSubtitle: $('pageSubtitle'),
    channelCount: $('channelCount'),
    emptyState: $('emptyState'),
    emptyTitle: $('emptyTitle'),
    emptySub: $('emptySub'),
    loadingState: $('loadingState'),
    loadingTitle: $('loadingTitle'),
    loadingSub: $('loadingSub'),
    video: $('video'),
    playerOverlay: $('playerOverlay'),
    overlayTitle: $('overlayTitle'),
    overlaySub: $('overlaySub'),
    nowName: $('nowName'),
    nowSub: $('nowSub'),
    nowLogo: $('nowLogo'),
    nowLogoImg: $('nowLogoImg'),
    nowLogoFallback: $('nowLogoFallback'),
    badgeLive: $('badgeLive'),
    badgeQuality: $('badgeQuality'),
    badgeSource: $('badgeSource'),
    sourceInfo: $('sourceInfo'),
    btnPlayPause: $('btnPlayPause'),
    btnPrev: $('btnPrev'),
    btnNext: $('btnNext'),
    btnStop: $('btnStop'),
    btnMute: $('btnMute'),
    btnFavorite: $('btnFavorite'),
    btnRetry: $('btnRetry'),
    btnPiP: $('btnPiP'),
    btnFullscreen: $('btnFullscreen'),
    btnCopyLink: $('btnCopyLink'),
    btnStreamHeaders: $('btnStreamHeaders'),
    btnOpenExternal: $('btnOpenExternal'),
    btnHideChannel: $('btnHideChannel'),
    btnPinChannel: $('btnPinChannel'),
    settingShowHidden: $('settingShowHidden'),
    btnUnhideAll: $('btnUnhideAll'),
    btnClearRecent: $('btnClearRecent'),
    btnClearFavorites: $('btnClearFavorites'),
    btnExportFavoritesM3u: $('btnExportFavoritesM3u'),
    btnExportFavoritesShared: $('btnExportFavoritesShared'),
    btnReload: $('btnReload'),
    btnLang: $('btnLang'),
    langLabel: $('langLabel'),
    btnOpenFile: $('btnOpenFile'),
    btnAddUrl: $('btnAddUrl'),
    btnOpenRepo: $('btnOpenRepo'),
    btnOpenReleases: $('btnOpenReleases'),
    navHome: $('navHome'),
    navFavorites: $('navFavorites'),
    navRecent: $('navRecent'),
    navSettings: $('navSettings'),
    favCount: $('favCount'),
    sidebarStatus: $('sidebarStatus'),
    brandSub: $('brandSub'),
    toast: $('toast'),
    mainContent: $('mainContent'),
    settingsView: $('settingsView'),
    sortSelect: $('sortSelect'),
    qualitySelect: $('qualitySelect'),
    audioTrackSelect: $('audioTrackSelect'),
    channelPlaybackEngineSelect: $('channelPlaybackEngineSelect'),
    videoFitSelect: $('videoFitSelect'),
    settingVideoFitDefault: $('settingVideoFitDefault'),
    settingDefaultVolume: $('settingDefaultVolume'),
    settingDefaultVolumeValue: $('settingDefaultVolumeValue'),
    btnResetChannelVolume: $('btnResetChannelVolume'),
    subtitleTrackSelect: $('subtitleTrackSelect'),
    btnLoadSubtitle: $('btnLoadSubtitle'),
    subtitleFileInput: $('subtitleFileInput'),
    btnKeyboardHelp: $('btnKeyboardHelp'),
    keyboardShortcutsModal: $('keyboardShortcutsModal'),
    keyboardShortcutsBackdrop: $('keyboardShortcutsBackdrop'),
    keyboardShortcutsClose: $('keyboardShortcutsClose'),
    btnResetKeyboardShortcuts: $('btnResetKeyboardShortcuts'),
    keyboardShortcutCaptureHint: $('keyboardShortcutCaptureHint'),
    settingSubtitleSize: $('settingSubtitleSize'),
    settingChannelSubtitleSize: $('settingChannelSubtitleSize'),
    settingSubtitleDelay: $('settingSubtitleDelay'),
    settingPrefSub: $('settingPrefSub'),
    settingSubtitleDelayValue: $('settingSubtitleDelayValue'),
    settingChannelSubtitleDelay: $('settingChannelSubtitleDelay'),
    settingChannelSubtitleDelayValue: $('settingChannelSubtitleDelayValue'),
    btnResetChannelSubtitleDelay: $('btnResetChannelSubtitleDelay'),
    btnAudioOnly: $('btnAudioOnly'),
    btnAlwaysOnTop: $('btnAlwaysOnTop'),
    btnMiniPlayer: $('btnMiniPlayer'),
    btnOpenVlc: $('btnOpenVlc'),
    btnHealthCheck: $('btnHealthCheck'),
    infoGroup: $('infoGroup'),
    infoQuality: $('infoQuality'),
    infoMirrors: $('infoMirrors'),
    infoFormat: $('infoFormat'),
    mirrorsList: $('mirrorsList'),
    healthLog: $('healthLog'),
    settingTheme: $('settingTheme'),
    settingAccent: $('settingAccent'),
    settingFontSize: $('settingFontSize'),
    settingCompact: $('settingCompact'),
    settingBuffer: $('settingBuffer'),
    settingPlaybackEngine: $('settingPlaybackEngine'),
    btnCheckCodecSupport: $('btnCheckCodecSupport'),
    codecCapabilityResults: $('codecCapabilityResults'),
    settingAutoNextMirror: $('settingAutoNextMirror'),
    settingResume: $('settingResume'),
    settingLowData: $('settingLowData'),
    settingAutoRefresh: $('settingAutoRefresh'),
    settingLastSync: $('settingLastSync'),
    customSourcesCount: $('customSourcesCount'),
    customSourcesList: $('customSourcesList'),
    btnSyncNow: $('btnSyncNow'),
    btnClearCache: $('btnClearCache'),
    btnExportData: $('btnExportData'),
    btnExportEncryptedData: $('btnExportEncryptedData'),
    btnImportData: $('btnImportData'),
    importDataFile: $('importDataFile'),
    btnCheckUpdate: $('btnCheckUpdate'),
    btnOpenUpdate: $('btnOpenUpdate'),
    updateStatus: $('updateStatus'),
    updateLatest: $('updateLatest'),
    settingsAppVersion: $('settingsAppVersion'),
    nowPill: $('nowPill'),
    diagLog: $('diagLog'),
    diagLastError: $('diagLastError'),
    diagPlayState: $('diagPlayState'),
    btnCopyDiag: $('btnCopyDiag'),
    btnClearDiag: $('btnClearDiag'),
    hiddenChannelsList: $('hiddenChannelsList'),
    playStats: $('playStats'),
    bufferingAdvice: $('bufferingAdvice'),
    playbackSessionSummary: $('playbackSessionSummary'),
    btnApplySettings: $('btnApplySettings'),
    urlModal: $('urlModal'),
    appDialog: $('appDialog'),
    appDialogBackdrop: $('appDialogBackdrop'),
    appDialogTitle: $('appDialogTitle'),
    appDialogSub: $('appDialogSub'),
    appDialogField: $('appDialogField'),
    appDialogInput: $('appDialogInput'),
    appDialogActions: $('appDialogActions'),
    appDialogCancel: $('appDialogCancel'),
    appDialogOk: $('appDialogOk'),
    urlModalBackdrop: $('urlModalBackdrop'),
    urlModalTitle: $('urlModalTitle'),
    urlModalSub: $('urlModalSub'),
    urlModalNameLabel: $('urlModalNameLabel'),
    urlModalUrlLabel: $('urlModalUrlLabel'),
    urlModalName: $('urlModalName'),
    urlModalUrl: $('urlModalUrl'),
    urlModalCancel: $('urlModalCancel'),
    urlModalOk: $('urlModalOk'),
    vodModalTitle: $('vodModalTitle'),
    btnAddXtream: $('btnAddXtream'),
    xtreamModal: $('xtreamModal'),
    xtreamModalBackdrop: $('xtreamModalBackdrop'),
    xtreamModalTitle: $('xtreamModalTitle'),
    xtreamModalSub: $('xtreamModalSub'),
    xtreamModalServerLabel: $('xtreamModalServerLabel'),
    xtreamModalServer: $('xtreamModalServer'),
    xtreamModalUserLabel: $('xtreamModalUserLabel'),
    xtreamModalUser: $('xtreamModalUser'),
    xtreamModalPassLabel: $('xtreamModalPassLabel'),
    xtreamModalPass: $('xtreamModalPass'),
    xtreamModalNameLabel: $('xtreamModalNameLabel'),
    xtreamModalName: $('xtreamModalName'),
    xtreamModalStatus: $('xtreamModalStatus'),
    xtreamModalCancel: $('xtreamModalCancel'),
    xtreamModalOk: $('xtreamModalOk'),
    btnXtreamVod: $('btnXtreamVod'),
    btnGlobalSearch: $('btnGlobalSearch'),
    globalSearchModal: $('globalSearchModal'),
    globalSearchTitle: $('globalSearchTitle'),
    globalSearchBackdrop: $('globalSearchBackdrop'),
    globalSearchInput: $('globalSearchInput'),
    globalSearchChannels: $('globalSearchChannels'),
    globalSearchVod: $('globalSearchVod'),
    globalSearchEmpty: $('globalSearchEmpty'),
    globalSearchClose: $('globalSearchClose'),
    btnRecord: $('btnRecord'),
    recordingStatusCard: $('recordingStatusCard'),
    recordingStatusText: $('recordingStatusText'),
    btnRecordingToggle: $('btnRecordingToggle'),
    btnOpenRecordingsFolder: $('btnOpenRecordingsFolder'),
    vodModal: $('vodModal'),
    vodModalBackdrop: $('vodModalBackdrop'),
    vodAccountSelect: $('vodAccountSelect'),
    vodTabMovies: $('vodTabMovies'),
    vodTabSeries: $('vodTabSeries'),
    vodSearch: $('vodSearch'),
    vodCategoryChips: $('vodCategoryChips'),
    vodContinueRow: $('vodContinueRow'),
    vodGrid: $('vodGrid'),
    vodSeriesDetail: $('vodSeriesDetail'),
    vodStatus: $('vodStatus'),
    vodCloseModal: $('vodCloseModal'),
    xtreamAccountsList: $('xtreamAccountsList'),
    xtreamAccountsCount: $('xtreamAccountsCount'),
    streamHeadersModal: $('streamHeadersModal'),
    streamHeadersBackdrop: $('streamHeadersBackdrop'),
    streamHeadersSource: $('streamHeadersSource'),
    streamHeaderUserAgent: $('streamHeaderUserAgent'),
    streamHeaderReferer: $('streamHeaderReferer'),
    streamHeaderOrigin: $('streamHeaderOrigin'),
    streamHeadersReset: $('streamHeadersReset'),
    streamHeadersCancel: $('streamHeadersCancel'),
    streamHeadersSave: $('streamHeadersSave'),
    aboutText: $('aboutText'),
    volumeRange: $('volumeRange'),
    pillAll: $('pillAll'),
  };

  function t(key) {
    return (I18N[state.lang] && I18N[state.lang][key]) || I18N.en[key] || key;
  }

  function escapeHtml(str) {
    return String(str ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function normalizeText(s) {
    return String(s || '')
      .toLowerCase()
      .replace(/[\u064A]/g, '\u06CC') // ي -> ی
      .replace(/[\u0643]/g, '\u06A9') // ك -> ک
      .replace(/[\u200C\u200F\u200E\u00A0]/g, ' ')
      .replace(/[\u064B-\u065F]/g, '') // diacritics
      .replace(/[۰-۹٠-٩]/g, ch => String('۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩'.indexOf(ch) % 10))
      .replace(/[^\p{L}\p{N}]+/gu, ' ')
      .trim();
  }

  function normalizeSearchText(value) {
    return normalizeText(value)
      .replace(/\b(channel|channels)\b|شبکه|کانال|چنل/gu, 'channel')
      .replace(/\b(television|tv)\b|تلویزیون|تلوزیون|سیما/gu, 'tv')
      .replace(/\b(radio)\b|رادیو|راديو/gu, 'radio');
  }

  function editDistanceWithin(a, b, limit) {
    const aa = Array.from(a), bb = Array.from(b);
    if (Math.abs(aa.length - bb.length) > limit) return false;
    let prev = Array.from({ length: bb.length + 1 }, (_, i) => i);
    let prevPrev = null;
    for (let i = 1; i <= aa.length; i++) {
      const next = [i];
      let rowMin = i;
      for (let j = 1; j <= bb.length; j++) {
        const transposition = prevPrev && i > 1 && j > 1 && aa[i-1] === bb[j-2] && aa[i-2] === bb[j-1]
          ? prevPrev[j-2] + 1 : Number.POSITIVE_INFINITY;
        next[j] = Math.min(next[j-1] + 1, prev[j] + 1, prev[j-1] + (aa[i-1] === bb[j-1] ? 0 : 1), transposition);
        rowMin = Math.min(rowMin, next[j]);
      }
      if (rowMin > limit) return false;
      prevPrev = prev;
      prev = next;
    }
    return prev[bb.length] <= limit;
  }

  function matchesFuzzySearch(query, haystack) {
    if (!query) return true;
    if (haystack.includes(query)) return true;
    const hayTokens = haystack.split(/\s+/).filter(Boolean);
    const queryTokens = query.split(/\s+/).filter(Boolean);
    return queryTokens.length > 0 && queryTokens.every(term => hayTokens.some(token =>
      token.includes(term) || (term.length >= 4 && editDistanceWithin(term, token, term.length >= 8 ? 2 : 1))));
  }

  const SEMANTIC_SEARCH_GROUPS = [
    ['football','soccer','match','league','futbol','فوتبال','مسابقه','لیگ'],
    ['sports','sport','athletics','ورزشی','ورزش'],
    ['movie','film','cinema','feature','فیلم','سینما'],
    ['news','breaking','current affairs','اخبار','خبر','خبری'],
    ['documentary','docu','wildlife','history','مستند','حیات وحش','تاریخ'],
    ['kids','children','cartoon','animation','کودک','کارتون','انیمیشن'],
    ['music','song','concert','موسیقی','آهنگ','کنسرت'],
    ['cooking','food','recipe','culinary','آشپزی','غذا','دستور پخت'],
    ['series','drama','tv show','سریال','درام'],
  ].map(group => group.map(term => normalizeSearchText(term)));

  function semanticSearchMatches(query, haystack) {
    const terms = normalizeSearchText(query).split(/\s+/).filter(Boolean);
    if (!terms.length) return true;
    const groups = terms.map(term => SEMANTIC_SEARCH_GROUPS.find(group => group.includes(term)));
    if (!groups.some(Boolean)) return false;
    return terms.every((term, index) => {
      if (matchesFuzzySearch(term, haystack)) return true;
      const aliases = groups[index];
      return !!aliases && aliases.some(alias => haystack.includes(alias));
    });
  }

  function hashKey(str) {
    // Simple stable hash for channel identity (djb2-ish)
    let h = 5381;
    const s = String(str || '');
    for (let i = 0; i < s.length; i++) {
      h = ((h << 5) + h) ^ s.charCodeAt(i);
    }
    return (h >>> 0).toString(36);
  }

  function debounce(fn, ms) {
    let timer = null;
    return (...args) => {
      clearTimeout(timer);
      timer = setTimeout(() => fn(...args), ms);
    };
  }

  function downloadBlob(content, filename, mime = 'application/octet-stream') {
    const blob = new Blob([content], { type: mime });
    const objectUrl = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = objectUrl;
    link.download = String(filename || 'download.bin').replace(/[\\/\u0000-\u001f]/g, '_');
    link.style.display = 'none';
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(objectUrl), 30000);
  }

  function showToast(message, type = '') {
    el.toast.textContent = message;
    el.toast.className = 'toast show' + (type ? ' ' + type : '');
    clearTimeout(showToast._timer);
    // Long explanations (e.g. why playback failed) need more time than a one-word confirmation.
    showToast._timer = setTimeout(() => { el.toast.classList.remove('show'); }, Math.min(9000, 2400 + Math.max(0, el.toast.textContent.length - 30) * 45));
  }

  function setStatus(text) {
    el.sidebarStatus.textContent = text;
  }

  function logEvent(level, msg, meta) {
    const entry = {
      ts: new Date().toISOString(),
      level: level || 'info',
      msg: String(msg || ''),
      meta: meta && typeof meta === 'object' ? meta : undefined,
    };
    state.logs.push(entry);
    if (state.logs.length > 300) state.logs = state.logs.slice(-300);
    if (level === 'error') state.lastError = entry.msg;
    if (el.diagLastError && level === 'error') el.diagLastError.textContent = entry.msg.slice(0, 160);
    // lightweight render only when settings is open
    if (state.nav === 'settings') renderDiagLog();
  }

  function renderDiagLog() {
    if (el.diagLastError) el.diagLastError.textContent = state.lastError || '—';
    if (el.diagPlayState) {
      const ch = getChannelByKey(state.playing.channelKey);
      const s = state.playStats || {};
      const parts = [];
      if (ch) parts.push(ch.name);
      if (s.freshness === 'paused') parts.push(t('statsPausedLastSample'));
      else if (s.freshness === 'ended') parts.push(t('statsEndedLastSample'));
      if (s.resolution) parts.push(s.resolution);
      if (s.bitrate) parts.push(s.bitrate);
      if (s.buffer) parts.push('buf ' + s.buffer);
      if (s.liveLatency) parts.push('live ' + s.liveLatency);
      if (s.dropped) parts.push('drop ' + s.dropped);
      el.diagPlayState.textContent = parts.join(' · ') || '—';
    }
    if (!el.diagLog) return;
    const items = state.logs.slice(-80).reverse();
    if (!items.length) {
      el.diagLog.innerHTML = `<div class="muted-note">${state.lang === 'fa' ? 'هنوز رویدادی ثبت نشده.' : 'No events yet.'}</div>`;
      return;
    }
    el.diagLog.innerHTML = items.map(e => {
      const t = e.ts ? e.ts.replace('T',' ').replace('Z','').slice(11, 19) : '';
      const cls = e.level === 'error' ? 'error' : (e.level === 'warn' ? 'warn' : (e.level === 'good' ? 'good' : ''));
      return `<div class="diag-line ${cls}"><span class="diag-time">${escapeHtml(t)}</span>${escapeHtml(e.msg)}</div>`;
    }).join('');
  }

  function emptyPlayStats(engine = '') {
    return { engine, freshness: 'current', resolution: null, bitrate: null, buffer: null, liveLatency: null, dropped: null, codec: null };
  }

  let playbackSessionTelemetry = null;

  function setPlayStatsFreshness(freshness) {
    if (!state.playStats) state.playStats = emptyPlayStats(state.playing.activeEngine);
    state.playStats.freshness = ['paused', 'ended'].includes(freshness) ? freshness : 'current';
    renderPlayStats();
  }

  function playbackEngineLabel(engine) {
    const labels = {
      'hls.js': 'HLS.js',
      'html5-native': t('engineHtml5Native'),
      libvlc: t('engineLibVlc'),
      'libvlc-failed': t('engineLibVlcFailed'),
      failed: t('enginePlaybackFailed'),
      stopped: t('engineStopped'),
    };
    return labels[engine] || t('engineNotStarted');
  }

  function renderPlayStats() {
    if (!el.playStats) return;
    const s = state.playStats || emptyPlayStats();
    const value = (key, formatter = item => item) => s[key] == null || s[key] === ''
      ? t('statsUnknown')
      : formatter(s[key]);
    const bufferMeter = window.BufferProfilePolicy.bufferMeterState(s.buffer);
    const bufferValue = bufferMeter.available ? `${bufferMeter.seconds.toFixed(1)}s` : t('statsUnknown');
    const bufferTrack = bufferMeter.available
      ? `<span class="buffer-meter-track" data-level="${escapeHtml(bufferMeter.level)}" role="meter" aria-label="${escapeHtml(t('statsBufferAhead'))}" aria-valuemin="0" aria-valuemax="${Number(bufferMeter.maxSeconds)}" aria-valuenow="${Math.min(bufferMeter.seconds, bufferMeter.maxSeconds)}" aria-valuetext="${escapeHtml(bufferValue)}"><span class="buffer-meter-fill" style="width:${Number(bufferMeter.percent)}%"></span></span>`
      : '<span class="buffer-meter-track" data-level="unknown" aria-hidden="true"><span class="buffer-meter-fill" style="width:0%"></span></span>';
    const freshnessLabel = s.freshness === 'paused' ? t('statsPausedLastSample')
      : s.freshness === 'ended' ? t('statsEndedLastSample') : '';
    const parts = [
      `<span class="stats-engine"><strong>${escapeHtml(t('statsActiveEngine'))}:</strong> ${escapeHtml(playbackEngineLabel(s.engine || state.playing.activeEngine))}</span>`,
      ...(freshnessLabel ? [`<span class="stats-freshness" data-state="${escapeHtml(s.freshness)}">${escapeHtml(freshnessLabel)}</span>`] : []),
      `<span>📐 ${escapeHtml(t('statsResolution'))}: ${escapeHtml(value('resolution'))}</span>`,
      `<span>📶 ${escapeHtml(t('statsBitrate'))}: ${escapeHtml(value('bitrate'))}</span>`,
      `<span class="buffer-meter-wrap" title="${escapeHtml(t('bufferMeterScaleNote'))}"><span>⏳ ${escapeHtml(t('statsBufferAhead'))}: ${escapeHtml(bufferValue)}</span>${bufferTrack}</span>`,
      `<span>⏱ ${escapeHtml(t('statsLiveLatency'))}: ${escapeHtml(value('liveLatency'))}</span>`,
      `<span>🎞 ${escapeHtml(t('statsCodec'))}: ${escapeHtml(value('codec'))}</span>`,
      `<span>⚠ ${escapeHtml(t('statsDroppedFrames'))}: ${escapeHtml(value('dropped', String))}</span>`,
    ];
    el.playStats.innerHTML = parts.join('');
    refreshCurrentCodecCapabilityMatch();
  }

  function formatPlaybackSessionDuration(milliseconds) {
    const totalSeconds = Math.max(0, Math.floor(Number(milliseconds) / 1000) || 0);
    const hours = Math.floor(totalSeconds / 3600);
    const minutes = Math.floor((totalSeconds % 3600) / 60);
    const seconds = totalSeconds % 60;
    return hours
      ? `${hours}:${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
      : `${minutes}:${String(seconds).padStart(2, '0')}`;
  }

  function renderPlaybackSessionSummary() {
    if (!el.playbackSessionSummary) return;
    const report = window.PlaybackDiagnosticsPolicy.snapshot(playbackSessionTelemetry, Date.now());
    if (!report || !report.hasPlayed) {
      el.playbackSessionSummary.hidden = true;
      el.playbackSessionSummary.textContent = '';
      return;
    }
    const channel = getChannelByKey(report.channelKey);
    const engineTimes = Object.entries(report.engineTimesMs)
      .filter(([, milliseconds]) => milliseconds > 0)
      .map(([engine, milliseconds]) => `${playbackEngineLabel(engine)} ${formatPlaybackSessionDuration(milliseconds)}`);
    const currentEngine = report.activeEngine && !engineTimes.length ? playbackEngineLabel(report.activeEngine) : '';
    const parts = [
      channel && channel.name ? channel.name : '',
      `${t('sessionPlayingTime')}: ${formatPlaybackSessionDuration(report.playingMs)}`,
      `${t('sessionStallCount')}: ${report.stallCount}`,
      `${t('sessionStallDuration')}: ${formatPlaybackSessionDuration(report.stallMs)}`,
      `${t('sessionEngineBreakdown')}: ${engineTimes.join(' / ') || currentEngine || t('statsUnknown')}`,
    ].filter(Boolean);
    el.playbackSessionSummary.hidden = false;
    el.playbackSessionSummary.setAttribute('aria-label', t('playbackSessionSummary'));
    el.playbackSessionSummary.textContent = parts.join(' · ');
  }

  function resetPlaybackSession(channelKey) {
    playbackSessionTelemetry = window.PlaybackDiagnosticsPolicy.createSession(channelKey, Date.now());
    if (el.bufferingAdvice) {
      el.bufferingAdvice.hidden = true;
      el.bufferingAdvice.textContent = '';
    }
    renderPlaybackSessionSummary();
  }

  function renderBufferingAdvice() {
    if (!el.bufferingAdvice || !playbackSessionTelemetry) return;
    const advice = window.PlaybackDiagnosticsPolicy.recommendBufferResponse({
      engine: state.playing.activeEngine,
      profile: window.BufferProfilePolicy.normalizeBufferProfile(state.settings && state.settings.buffer),
      bufferAhead: state.playStats && state.playStats.buffer,
      constrained: !!(state.settings && (state.settings.weakNetworkMode || state.settings.lowData || state.settings.antiLagMode || state.settings.batterySaver)),
    });
    let message = t(advice.code);
    if (advice.nextProfile) {
      const profileLabel = t(advice.nextProfile === 'low' ? 'bufferProfileLow'
        : advice.nextProfile === 'high' ? 'bufferProfileHigh' : 'bufferProfileMedium');
      message = message.replace('{profile}', profileLabel);
    }
    el.bufferingAdvice.textContent = message;
    el.bufferingAdvice.hidden = false;
  }

  function recordPlaybackWaiting() {
    if (!playbackSessionTelemetry) return false;
    const before = window.PlaybackDiagnosticsPolicy.snapshot(playbackSessionTelemetry, Date.now());
    if (!before || !before.playing) return false;
    if (state.playing.activeEngine === 'hls.js' && hlsInstance) updatePlayStatsFromHls(hlsInstance);
    else if (state.playing.activeEngine === 'html5-native') updatePlayStatsFromNativeVideo();
    const recorded = window.PlaybackDiagnosticsPolicy.markWaiting(playbackSessionTelemetry, Date.now());
    if (!recorded) return false;
    renderBufferingAdvice();
    renderPlaybackSessionSummary();
    return true;
  }

  function recordPlaybackResumed() {
    if (!playbackSessionTelemetry) return;
    window.PlaybackDiagnosticsPolicy.markPlaying(playbackSessionTelemetry, Date.now());
    if (!codecCapabilityCheckStarted) {
      codecCapabilityCheckStarted = true;
      void checkLocalCodecCapabilities();
    }
    renderPlaybackSessionSummary();
  }

  function recordPlaybackPaused(ended = false) {
    if (!playbackSessionTelemetry) return;
    const now = Date.now();
    if (ended) window.PlaybackDiagnosticsPolicy.markEnded(playbackSessionTelemetry, now);
    else window.PlaybackDiagnosticsPolicy.markPaused(playbackSessionTelemetry, now);
    renderPlaybackSessionSummary();
  }

  let codecCapabilityCheckGeneration = 0;
  let codecCapabilityCheckStarted = false;
  let localCodecCapabilityById = null;

  function currentCodecCapabilityMatchText() {
    if (!localCodecCapabilityById) return t('codecSupportNotChecked');
    const reported = state.playStats && state.playStats.codec;
    if (!reported) return t('codecNoCurrentCodec');
    const matches = window.CodecCapabilityPolicy.matchReportedCodecFamilies(reported);
    if (!matches.length) return t('codecFamilyUnrecognized');
    const statusLabels = {
      supported: 'codecSupported',
      possible: 'codecPossible',
      unsupported: 'codecUnsupported',
      unknown: 'codecUnknown',
    };
    const rows = matches.map(codec => `${codec.label}: ${t(statusLabels[localCodecCapabilityById.get(codec.id) || 'unknown'])}`);
    return `${rows.join(' · ')}. ${t('codecFamilyMatchNote')}`;
  }

  function refreshCurrentCodecCapabilityMatch() {
    if (!el.codecCapabilityResults) return;
    const currentValue = el.codecCapabilityResults.querySelector('[data-codec-current-value]');
    if (currentValue) currentValue.textContent = state.playStats && state.playStats.codec || t('codecNoCurrentCodec');
    const target = el.codecCapabilityResults.querySelector('[data-codec-current-match]');
    if (target) target.textContent = `${t('codecLocalMatch')}: ${currentCodecCapabilityMatchText()}`;
  }

  async function checkLocalCodecCapabilities() {
    if (!el.codecCapabilityResults) return;
    const generation = ++codecCapabilityCheckGeneration;
    if (el.btnCheckCodecSupport) el.btnCheckCodecSupport.disabled = true;
    el.codecCapabilityResults.textContent = t('codecSupportChecking');
    try {
      const mediaSource = window.MediaSource;
      const mediaCapabilities = typeof navigator !== 'undefined' ? navigator.mediaCapabilities : null;
      const videoElement = el.video;
      const results = await Promise.all(window.CodecCapabilityPolicy.CODECS.map(async codec => {
        let mse = null;
        if (mediaSource && typeof mediaSource.isTypeSupported === 'function') {
          try { mse = !!mediaSource.isTypeSupported(codec.mime); } catch (_) {}
        }
        let html5 = 'no';
        if (videoElement && typeof videoElement.canPlayType === 'function') {
          try { html5 = window.CodecCapabilityPolicy.normalizeCanPlayType(videoElement.canPlayType(codec.mime)); } catch (_) {}
        }
        let media = null;
        if (mediaCapabilities && typeof mediaCapabilities.decodingInfo === 'function') {
          try {
            const info = await mediaCapabilities.decodingInfo(window.CodecCapabilityPolicy.mediaCapabilityConfig(codec));
            media = {
              supported: !!info.supported,
              smooth: !!info.smooth,
              powerEfficient: !!info.powerEfficient,
            };
          } catch (_) {}
        }
        return { codec, mse, html5, media };
      }));
      if (generation !== codecCapabilityCheckGeneration) return;
      localCodecCapabilityById = new Map(results.map(result => [result.codec.id, window.CodecCapabilityPolicy.summarizeCapability({
        mse: result.mse,
        html5: result.html5,
        mediaCapabilities: result.media,
      })]));
      const container = el.codecCapabilityResults;
      container.replaceChildren();
      const current = document.createElement('div');
      current.className = 'codec-current-status';
      const currentLabel = document.createElement('strong');
      currentLabel.textContent = t('codecCurrentStream') + ': ';
      const currentValue = document.createElement('span');
      currentValue.setAttribute('data-codec-current-value', '');
      currentValue.textContent = state.playStats && state.playStats.codec || t('codecNoCurrentCodec');
      const currentMatch = document.createElement('span');
      currentMatch.className = 'codec-current-match';
      currentMatch.setAttribute('data-codec-current-match', '');
      current.append(currentLabel, currentValue, currentMatch);
      container.appendChild(current);
      refreshCurrentCodecCapabilityMatch();
      for (const result of results) {
        const row = document.createElement('div');
        row.className = 'codec-capability-row';
        const title = document.createElement('strong');
        title.textContent = result.codec.label;
        const summary = document.createElement('span');
        const summaryStatus = window.CodecCapabilityPolicy.summarizeCapability({
          mse: result.mse,
          html5: result.html5,
          mediaCapabilities: result.media,
        });
        summary.textContent = t(summaryStatus === 'supported' ? 'codecSupported'
          : summaryStatus === 'possible' ? 'codecPossible'
            : summaryStatus === 'unsupported' ? 'codecUnsupported' : 'codecUnknown');
        const details = document.createElement('span');
        const mseText = result.mse == null ? t('codecUnknown') : (result.mse ? t('codecSupported') : t('codecUnsupported'));
        const htmlText = result.html5 === 'probably' ? t('codecSupported')
          : result.html5 === 'maybe' ? t('codecPossible') : t('codecUnsupported');
        const mediaText = result.media == null ? t('codecUnknown')
          : `${result.media.supported ? t('codecSupported') : t('codecUnsupported')}${result.media.smooth ? ` · ${t('codecSmooth')}` : ''}${result.media.powerEfficient ? ` · ${t('codecPowerEfficient')}` : ''}`;
        details.textContent = `${t('codecMse')}: ${mseText} · ${t('codecHtml5')}: ${htmlText} · ${t('codecMediaCapabilities')}: ${mediaText}`;
        row.append(title, summary, details);
        container.appendChild(row);
      }
    } catch (_) {
      if (generation === codecCapabilityCheckGeneration) {
        el.codecCapabilityResults.textContent = t('codecSupportFailed');
      }
    } finally {
      if (generation === codecCapabilityCheckGeneration && el.btnCheckCodecSupport) {
        el.btnCheckCodecSupport.disabled = false;
      }
    }
  }

  function setActivePlaybackEngine(engine) {
    if (!state.playing) return;
    const changed = state.playing.activeEngine !== engine;
    state.playing.activeEngine = engine;
    if (playbackSessionTelemetry) {
      const now = Date.now();
      window.PlaybackDiagnosticsPolicy.setEngine(playbackSessionTelemetry, engine, now);
      if (['stopped', 'failed', 'libvlc-failed'].includes(engine)) {
        window.PlaybackDiagnosticsPolicy.markPaused(playbackSessionTelemetry, now);
      }
      renderPlaybackSessionSummary();
    }
    if (changed) state.playStats = emptyPlayStats(engine);
    renderPlayStats();
    const status = document.getElementById('infoEngine');
    if (!status) return;
    if (status.dataset) status.dataset.engineState = ['hls.js', 'html5-native', 'libvlc'].includes(engine)
      ? 'active'
      : (['failed', 'libvlc-failed'].includes(engine) ? 'failed' : 'idle');
    status.textContent = playbackEngineLabel(engine);
  }

  function updatePlayStatsFromHls(hls) {
    if (!hls || state.playing.activeEngine !== 'hls.js') return;
    try {
      state.playStats.engine = 'hls.js';
      const lvl = hls.levels && hls.levels[hls.currentLevel];
      state.playStats.resolution = lvl && lvl.height ? `${lvl.height}p` : null;
      state.playStats.bitrate = lvl && lvl.bitrate ? `${(lvl.bitrate / 1000000).toFixed(2)} Mbps` : null;
      state.playStats.codec = lvl && (lvl.videoCodec || lvl.audioCodec)
        ? [lvl.videoCodec, lvl.audioCodec].filter(Boolean).join('/') : null;

      // Read buffer from the media element, limited to the contiguous range containing the playhead.
      const video = el.video;
      if (video && video.buffered) {
        const ranges = [];
        for (let index = 0; index < video.buffered.length; index += 1) {
          try { ranges.push([video.buffered.start(index), video.buffered.end(index)]); } catch (_) {}
        }
        state.playStats.buffer = window.BufferProfilePolicy.bufferAheadSeconds(ranges, Number(video.currentTime) || 0).toFixed(1) + 's';
      } else {
        state.playStats.buffer = null;
      }
      const latency = Number(hls.latency);
      const syncPosition = hls.liveSyncPosition;
      state.playStats.liveLatency = syncPosition != null && Number.isFinite(Number(syncPosition)) &&
        Number.isFinite(latency) && latency > 0 && latency <= 600 ? latency.toFixed(1) + 's' : null;
      state.playStats.dropped = null;
      if (video && typeof video.getVideoPlaybackQuality === 'function') {
        const quality = video.getVideoPlaybackQuality();
        if (quality && typeof quality.droppedVideoFrames === 'number' && Number.isFinite(quality.droppedVideoFrames)) state.playStats.dropped = quality.droppedVideoFrames;
      } else if (video && typeof video.webkitDroppedFrameCount === 'number' && Number.isFinite(video.webkitDroppedFrameCount)) {
        state.playStats.dropped = video.webkitDroppedFrameCount;
      }
    } catch (_) {}
    renderPlayStats();
  }

  function updatePlayStatsFromNativeVideo() {
    if (state.playing.activeEngine !== 'html5-native' || !el.video) return;
    const video = el.video;
    state.playStats.engine = 'html5-native';
    state.playStats.bitrate = null;
    state.playStats.liveLatency = null;
    state.playStats.codec = null;
    state.playStats.resolution = video.videoWidth && video.videoHeight
      ? `${video.videoWidth}x${video.videoHeight}` : null;
    try {
      const ranges = [];
      if (video.buffered) {
        for (let index = 0; index < video.buffered.length; index += 1) {
          try { ranges.push([video.buffered.start(index), video.buffered.end(index)]); } catch (_) {}
        }
      }
      state.playStats.buffer = window.BufferProfilePolicy.bufferAheadSeconds(ranges, Number(video.currentTime) || 0).toFixed(1) + 's';
    } catch (_) {
      state.playStats.buffer = null;
    }
    state.playStats.dropped = null;
    try {
      if (typeof video.getVideoPlaybackQuality === 'function') {
        const quality = video.getVideoPlaybackQuality();
        if (quality && typeof quality.droppedVideoFrames === 'number' && Number.isFinite(quality.droppedVideoFrames)) state.playStats.dropped = quality.droppedVideoFrames;
      } else if (typeof video.webkitDroppedFrameCount === 'number' && Number.isFinite(video.webkitDroppedFrameCount)) {
        state.playStats.dropped = video.webkitDroppedFrameCount;
      }
    } catch (_) {}
    renderPlayStats();
  }

  async function copyDiagnostics() {
    const lines = [];
    lines.push('4Kings TV Desktop diagnostics');
    lines.push('version=' + (window._appVersion || 'unknown'));
    lines.push('time=' + new Date().toISOString());
    lines.push('lang=' + state.lang);
    lines.push('activePack=' + state.activePackId);
    lines.push('settings=' + JSON.stringify(state.settings));
    const ch = getChannelByKey(state.playing.channelKey);
    if (ch) {
      lines.push('channel=' + (ch.name || ''));
      const src = (ch.sources||[])[state.playing.sourceIndex] || null;
      // The report is meant to be shared, and IPTV links often carry the user's own login or token.
      try { const link = new URL(src.url); lines.push(`source=${link.protocol}//${link.host}/… (${isHlsUrl(src.url) ? 'HLS' : 'direct'})`); } catch (_) { /* no usable link */ }
    }
    lines.push('lastError=' + (state.lastError || ''));
    lines.push('--- logs ---');
    state.logs.slice(-120).forEach(e => lines.push(`[${e.ts}] [${e.level}] ${e.msg}`));
    const text = lines.join('\n');
    try {
      await navigator.clipboard.writeText(text);
      showToast(state.lang === 'fa' ? 'گزارش کپی شد' : 'Diagnostics copied', 'good');
    } catch (_) {
      // fallback
      const ta = document.createElement('textarea');
      ta.value = text; document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); showToast(state.lang === 'fa' ? 'گزارش کپی شد' : 'Diagnostics copied', 'good'); } catch(e) { showToast('Copy failed', 'error'); }
      ta.remove();
    }
  }

  // Persist the complete verified playlist bundle atomically in IndexedDB.
  // localStorage remains a small-cache/legacy fallback for older installations.
  function openPlaylistCacheDb() {
    return new Promise(resolve => {
      try {
        if (!globalThis.indexedDB) return resolve(null);
        const request = globalThis.indexedDB.open('4kings-tv-playlist-cache', 1);
        request.onupgradeneeded = () => {
          const db = request.result;
          if (!db.objectStoreNames.contains('packs')) db.createObjectStore('packs');
        };
        request.onsuccess = () => resolve(request.result);
        request.onerror = () => resolve(null);
        request.onblocked = () => resolve(null);
      } catch (_) { resolve(null); }
    });
  }

  function packCacheKey(packId) { return 'iptv-pack-cache:' + String(packId || ''); }

  async function saveCachedPackText(packId, text, extras = {}) {
    try {
      if (!packId || !text) return false;
      const record = {
        ts: Date.now(),
        text: String(text),
        alternativesText: String(extras.alternativesText || ''),
        backupText: String(extras.backupText || ''),
        revision: String(extras.revision || ''),
        sourceHost: String(extras.sourceHost || ''),
        verified: !!extras.verified,
        verifiedCount: Number.isInteger(extras.verifiedCount) ? extras.verifiedCount : (extras.verified ? 1 : 0),
        fileCount: Number.isInteger(extras.fileCount) ? extras.fileCount : 1,
      };
      const totalLength = record.text.length + record.alternativesText.length + record.backupText.length;
      if (totalLength > 8000000) return false;
      const db = await openPlaylistCacheDb();
      if (db) {
        const saved = await new Promise(resolve => {
          try {
            const tx = db.transaction('packs', 'readwrite');
            tx.objectStore('packs').put(record, String(packId));
            tx.oncomplete = () => resolve(true);
            tx.onerror = tx.onabort = () => resolve(false);
          } catch (_) { resolve(false); }
        });
        db.close();
        if (saved) return true;
      }
      // Keep old/unsupported environments usable, but only cache a small bundle.
      if (totalLength <= 1800000) {
        localStorage.setItem(packCacheKey(packId), JSON.stringify(record));
        return true;
      }
    } catch (_) { /* storage quota or private browsing mode */ }
    return false;
  }

  async function loadCachedPackText(packId) {
    try {
      const db = await openPlaylistCacheDb();
      if (db) {
        const record = await new Promise(resolve => {
          try {
            const request = db.transaction('packs', 'readonly').objectStore('packs').get(String(packId));
            request.onsuccess = () => resolve(request.result || null);
            request.onerror = () => resolve(null);
          } catch (_) { resolve(null); }
        });
        db.close();
        if (record && typeof record.text === 'string' && record.text.length > 0) return record;
      }
      // Migrate/read older localStorage cache entries transparently.
      const raw = localStorage.getItem(packCacheKey(packId));
      if (!raw) return null;
      const old = JSON.parse(raw);
      if (old && typeof old.text === 'string' && old.text.length > 0) return {
        ts: old.ts || 0,
        text: old.text,
        alternativesText: typeof old.alternativesText === 'string' ? old.alternativesText : '',
        backupText: typeof old.backupText === 'string' ? old.backupText : '',
        revision: typeof old.revision === 'string' ? old.revision : '',
        sourceHost: typeof old.sourceHost === 'string' ? old.sourceHost : '',
        verified: !!old.verified,
        verifiedCount: Number.isInteger(old.verifiedCount) ? old.verifiedCount : (old.verified ? 1 : 0),
        fileCount: Number.isInteger(old.fileCount) ? old.fileCount : 1,
      };
    } catch (_) { /* cache miss */ }
    return null;
  }

  async function clearPackTextCache() {
    try {
      const db = await openPlaylistCacheDb();
      if (db) {
        await new Promise(resolve => {
          try {
            const tx = db.transaction('packs', 'readwrite');
            tx.objectStore('packs').clear();
            tx.oncomplete = tx.onerror = tx.onabort = () => resolve();
          } catch (_) { resolve(); }
        });
        db.close();
      }
      const keys = [];
      for (let i = 0; i < localStorage.length; i++) {
        const key = localStorage.key(i);
        if (key && key.startsWith('iptv-pack-cache:')) keys.push(key);
      }
      keys.forEach(key => localStorage.removeItem(key));
    } catch (_) {}
  }

  async function clearRetiredIndianPackCache() {
    try {
      const db = await openPlaylistCacheDb();
      if (db) {
        await new Promise(resolve => {
          try {
            const tx = db.transaction('packs', 'readwrite');
            tx.objectStore('packs').delete('indian');
            tx.oncomplete = tx.onerror = tx.onabort = () => resolve();
          } catch (_) { resolve(); }
        });
        db.close();
      }
    } catch (_) {}
    try { localStorage.removeItem(packCacheKey('indian')); } catch (_) {}
  }

  const PROFILE_SCOPED_FIELDS = [
    'lang', 'audioOnly', 'volume', 'activePackId', 'settings', 'customSources', 'favorites', 'recent', 'watchHabits', 'hiddenChannels',
    'channelRenames', 'pinnedChannels', 'lockedGroups', 'lockedChannels',
    'parentalPinHash', 'parentalPinSalt', 'reminders', 'keywordAlerts', 'sortBy',
    'favoritesOnly', 'countryFilter', 'qualityFilter', 'lastPlayed',
  ];

  function captureProfileSnapshot() {
    const snapshot = {};
    for (const key of PROFILE_SCOPED_FIELDS) {
      if (key === 'settings') snapshot[key] = { ...state.settings };
      else if (key === 'volume') snapshot[key] = Math.max(0, Math.min(100, Number(el.volumeRange && el.volumeRange.value) || 0));
      else snapshot[key] = state[key];
    }
    return snapshot;
  }

  function createEmptyProfileSnapshot() {
    return {
      lang: state.lang,
      audioOnly: false,
      volume: 100,
      activePackId: 'full',
      settings: { ...state.settings, kidsMode: false, parentalEnabled: false, autoRefreshHours: 0 },
      customSources: [], favorites: {}, recent: [], watchHabits: {}, hiddenChannels: {}, channelRenames: {},
      pinnedChannels: {}, lockedGroups: {}, lockedChannels: {}, parentalPinHash: '',
      parentalPinSalt: '', reminders: [], keywordAlerts: [], sortBy: 'default',
      favoritesOnly: false, countryFilter: '__all__', qualityFilter: '__all__',
      lastPlayed: null,
    };
  }

  let persistFailureReported = false;

  function persist() {
    try {
      if (state.profileData && state.activeProfileId) state.profileData[state.activeProfileId] = captureProfileSnapshot();
      const storable = sources => (sources || []).filter(source => source && !source._sessionOnly);
      const profileData = {};
      for (const [id, snapshot] of Object.entries(state.profileData || {})) {
        // The active profile's sources are already stored at the top level; a second copy only eats the quota.
        profileData[id] = { ...snapshot, customSources: id === state.activeProfileId ? [] : storable(snapshot && snapshot.customSources) };
      }
      const payload = {
        v: 2,
        lang: state.lang,
        activePackId: state.activePackId,
        customSources: storable(state.customSources),
        streamHeaderOverrides: state.streamHeaderOverrides || {},
        favorites: state.favorites,
        recent: state.recent.slice(0, 80),
        watchHabits: state.watchHabits || {},
        recommendationFeedback: state.recommendationFeedback || {},
        mirrorProfiles: state.mirrorProfiles || {},
        epgMappings: state.epgMappings || {},
        volume: Number(el.volumeRange.value),
        settings: state.settings,
        sortBy: state.sortBy,
        favoritesOnly: !!state.favoritesOnly,
        lastPlayed: state.lastPlayed,
        audioOnly: state.audioOnly,
        hiddenChannels: state.hiddenChannels,
        channelRenames: state.channelRenames || {},
        pinnedChannels: state.pinnedChannels || {},
        xtreamAccounts: (state.xtreamAccounts || []).slice(0, 10).map(acc => ({
          id: String(acc.id || ''), name: String(acc.name || '').slice(0, 80),
          server: String(acc.server || '').slice(0, 200), username: String(acc.username || '').slice(0, 120),
          password: String(acc.password || '').slice(0, 120), addedAt: Number(acc.addedAt) || 0,
          lastSyncAt: Number(acc.lastSyncAt) || 0,
          counts: acc.counts && typeof acc.counts === 'object' ? { live: Number(acc.counts.live) || 0, movies: Number(acc.counts.movies) || 0, series: Number(acc.counts.series) || 0 } : null,
        })),
        xtreamProgress: (() => {
          const entries = Object.entries(state.xtreamProgress || {})
            .filter(([, rec]) => rec && typeof rec === 'object' && Number(rec.pos) > 0)
            .sort((a, b) => (Number(b[1].at) || 0) - (Number(a[1].at) || 0))
            .slice(0, 400);
          return Object.fromEntries(entries);
        })(),
        lockedGroups: state.lockedGroups || {},
        lockedChannels: state.lockedChannels || {},
        parentalPinHash: state.parentalPinHash || '',
        parentalPinSalt: state.parentalPinSalt || '',
        reminders: (state.reminders || []).slice(0, 200),
        keywordAlerts: (state.keywordAlerts || []).slice(0, 50),
        profiles: (state.profiles || [{id:'default',name:'Default'}]).slice(0, 10),
        activeProfileId: state.activeProfileId || 'default',
        profileData,
        onboardingComplete: !!state.onboardingComplete,
        countryFilter: state.countryFilter || '__all__',
        qualityFilter: state.qualityFilter || '__all__',
        channelHealth: state.channelHealth || {},
        lastHealthReportAt: state.lastHealthReportAt || 0,
        playbackAttempts: (state.playbackAttempts || []).slice(-120).map(({id,channelKey,sourceIndex,sourceLabel,status,startedAt,endedAt,durationMs,bufferMode,bandwidthBps,detail}) => ({id,channelKey,sourceIndex,sourceLabel,status,startedAt,endedAt,durationMs,bufferMode,bandwidthBps,detail})),
      };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
      persistFailureReported = false;
      return true;
    } catch (error) {
      if (!persistFailureReported) {
        persistFailureReported = true;
        logEvent('error', 'Settings could not be saved: ' + String(error && error.name || 'unknown'));
      }
      return false;
    }
  }

  // A local playlist that does not fit the storage quota must not stop every
  // later settings change from being saved: keep it for this session only.
  function addLocalSource(source) {
    state.customSources.push(source);
    if (persist()) { showToast(t('fileLoaded'), 'good'); return; }
    source._sessionOnly = true;
    persist();
    showToast(state.lang === 'fa' ? 'فایل باز شد، اما برای ذخیرهٔ دائمی بزرگ است و پس از بستن برنامه باید دوباره باز شود.' : 'File opened, but it is too large to save; reopen it after restarting the app.', 'warn');
  }

  function loadPersisted() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return;
      const p = JSON.parse(raw);
      if (p && typeof p === 'object') {
        if (p.lang === 'fa' || p.lang === 'en') state.lang = p.lang;
        if (typeof p.activePackId === 'string') state.activePackId = p.activePackId;
        if (Array.isArray(p.customSources)) state.customSources = p.customSources.filter(Boolean).slice(0, 50);
        if (p.streamHeaderOverrides && typeof p.streamHeaderOverrides === 'object') state.streamHeaderOverrides = sanitizeStreamHeaderOverrides(p.streamHeaderOverrides);
        if (p.favorites && typeof p.favorites === 'object') state.favorites = p.favorites;
        if (Array.isArray(p.recent)) state.recent = p.recent.filter(Boolean).slice(0, 80);
        if (p.watchHabits && typeof p.watchHabits === 'object' && !Array.isArray(p.watchHabits)) state.watchHabits = sanitizeWatchHabits(p.watchHabits);
        if (p.recommendationFeedback && typeof p.recommendationFeedback === 'object') state.recommendationFeedback = p.recommendationFeedback;
        if (p.mirrorProfiles && typeof p.mirrorProfiles === 'object') state.mirrorProfiles = p.mirrorProfiles;
        if (p.epgMappings && typeof p.epgMappings === 'object') state.epgMappings = p.epgMappings;
        if (Number.isFinite(p.volume)) el.volumeRange.value = String(Math.max(0, Math.min(100, p.volume)));
        if (p.settings && typeof p.settings === 'object') {
          state.settings = { ...state.settings, ...p.settings };
          if (Number(p.settings.resourcePolicyVersion || 0) < 2) state.settings.resourcePolicyVersion = 0;
          if (!Object.prototype.hasOwnProperty.call(p.settings, 'defaultVolume') && Number.isFinite(p.volume)) {
            state.settings.defaultVolume = window.ChannelVolumePolicy.normalizeVolume(p.volume);
          }
        }
        if (typeof p.sortBy === 'string') state.sortBy = p.sortBy;
        if (typeof p.favoritesOnly === 'boolean') state.favoritesOnly = p.favoritesOnly;
        if (p.lastPlayed && typeof p.lastPlayed === 'object') state.lastPlayed = p.lastPlayed;
        if (typeof p.audioOnly === 'boolean') state.audioOnly = p.audioOnly;
        if (p.hiddenChannels && typeof p.hiddenChannels === 'object') state.hiddenChannels = p.hiddenChannels;
        if (p.channelRenames && typeof p.channelRenames === 'object') state.channelRenames = p.channelRenames;
        if (Array.isArray(p.xtreamAccounts)) {
          state.xtreamAccounts = p.xtreamAccounts.filter(acc => acc && typeof acc === 'object' && acc.id && acc.server && acc.username && acc.password).slice(0, 10);
        }
        if (p.xtreamProgress && typeof p.xtreamProgress === 'object' && !Array.isArray(p.xtreamProgress)) {
          const restored = {};
          for (const [key, rec] of Object.entries(p.xtreamProgress)) {
            if (!rec || typeof rec !== 'object' || !key.startsWith('xtvod:')) continue;
            const pos = Number(rec.pos);
            if (!Number.isFinite(pos) || pos <= 0) continue;
            restored[key] = {
              pos: Math.min(pos, 100 * 3600 * 12), dur: Math.max(0, Number(rec.dur) || 0), at: Number(rec.at) || 0,
              name: String(rec.name || '').slice(0, 200), url: String(rec.url || '').slice(0, 1000),
              group: String(rec.group || '').slice(0, 80), logoUrl: String(rec.logoUrl || '').slice(0, 600),
            };
          }
          state.xtreamProgress = restored;
        }
        if (p.pinnedChannels && typeof p.pinnedChannels === 'object') state.pinnedChannels = p.pinnedChannels;
        if (p.lockedGroups && typeof p.lockedGroups === 'object') state.lockedGroups = p.lockedGroups;
        if (p.lockedChannels && typeof p.lockedChannels === 'object') state.lockedChannels = p.lockedChannels;
        if (typeof p.parentalPinHash === 'string') state.parentalPinHash = p.parentalPinHash;
        if (typeof p.parentalPinSalt === 'string') state.parentalPinSalt = p.parentalPinSalt;
        if (Array.isArray(p.reminders)) state.reminders = p.reminders.filter(Boolean).slice(0, 200);
        if (Array.isArray(p.keywordAlerts)) state.keywordAlerts = p.keywordAlerts.filter(x => typeof x === 'string').slice(0, 50);
        if (Array.isArray(p.profiles) && p.profiles.length) state.profiles = p.profiles.slice(0, 10);
        if (typeof p.activeProfileId === 'string') state.activeProfileId = p.activeProfileId;
        if (p.profileData && typeof p.profileData === 'object' && !Array.isArray(p.profileData)) state.profileData = p.profileData;
        if (typeof p.onboardingComplete === 'boolean') state.onboardingComplete = p.onboardingComplete;
        else state.onboardingComplete = true; // Don't interrupt returning users on upgrade.
        if (typeof p.countryFilter === 'string') state.countryFilter = p.countryFilter;
        if (typeof p.qualityFilter === 'string') state.qualityFilter = p.qualityFilter;
        if (p.channelHealth && typeof p.channelHealth === 'object') state.channelHealth = p.channelHealth;
        if (Number.isFinite(p.lastHealthReportAt)) state.lastHealthReportAt = p.lastHealthReportAt;
        if (Array.isArray(p.playbackAttempts)) state.playbackAttempts = p.playbackAttempts.slice(-120).filter(item => item && typeof item === 'object' && typeof item.channelKey === 'string' && Number.isInteger(Number(item.sourceIndex)) && ['trying','playing','failed','interrupted'].includes(item.status)).map(item => ({
          id: String(item.id || ''), channelKey: item.channelKey.slice(0,240), sourceIndex: Math.max(0, Math.min(50000, Number(item.sourceIndex))),
          sourceLabel: cleanBackupText(item.sourceLabel,120), status: item.status, startedAt: Number(item.startedAt) || 0,
          endedAt: Number(item.endedAt) || 0, durationMs: Number(item.durationMs) || 0,
          bufferMode: ['low','medium','high'].includes(item.bufferMode) ? item.bufferMode : 'unknown',
          bandwidthBps: Number.isFinite(Number(item.bandwidthBps)) ? Math.max(0, Number(item.bandwidthBps)) : null,
          detail: cleanBackupText(item.detail,100),
        }));
      }
    } catch (_) { /* ignore */ }
  }

  function normalizeSettings() {
    const s = state.settings || {};
    // migrate old values
    const themeMap = { aurora: 'dark', oled: 'amoled', midnight: 'midnight', dark: 'dark', light: 'light', ocean: 'ocean', emerald: 'emerald', amoled: 'amoled' };
    const accentMap = { violet: 'violet', cyan: 'cyan', amber: 'amber', rose: 'rose', green: 'green', blue: 'blue', red: 'red' };
    const fontMap = { small: '13', normal: '15', large: '17', xlarge: '20' };
    const allowedFont = ['12','13','14','15','16','17','18','20','22','24'];
    s.theme = themeMap[s.theme] || 'dark';
    s.accent = accentMap[s.accent] || 'violet';
    const fs = fontMap[String(s.fontSize)] || String(s.fontSize || '15');
    s.fontSize = allowedFont.includes(fs) ? fs : '15';
    s.buffer = window.BufferProfilePolicy.normalizeBufferProfile(s.buffer);
    s.playbackEngine = window.PlaybackEnginePolicy
      ? window.PlaybackEnginePolicy.normalizeEnginePreference(s.playbackEngine)
      : (['auto', 'libvlc', 'browser'].includes(String(s.playbackEngine || '')) ? String(s.playbackEngine) : 'auto');
    const importManifests = [];
    const manifestIds = new Set();
    if (Array.isArray(s.importAdapterManifests) && window.ImportAdapterAPI) {
      for (const candidate of s.importAdapterManifests.slice(0, 20)) {
        try {
          const manifest = window.ImportAdapterAPI.validateManifest(candidate);
          if (manifestIds.has(manifest.id)) continue;
          manifestIds.add(manifest.id);
          importManifests.push(manifest);
        } catch (_) { /* ignore invalid persisted manifests */ }
      }
    }
    s.importAdapterManifests = importManifests;
    s.compact = !!s.compact;
    s.autoFailover = s.autoFailover !== false;
    s.resume = s.resume !== false;
    s.lowData = !!s.lowData;
    s.autoRefreshHours = Number.isFinite(Number(s.autoRefreshHours)) ? Number(s.autoRefreshHours) : 6;
    s.notifyPlaylistChanges = s.notifyPlaylistChanges !== false;
    s.smartRecommendations = s.smartRecommendations !== false;
    s.periodicHealthReport = !!s.periodicHealthReport;
    s.showHidden = !!s.showHidden;
    // Android-parity
    s.viewMode = ['list','grid','compact'].includes(s.viewMode) ? s.viewMode : 'list';
    s.showChannelNumbers = s.showChannelNumbers !== false;
    s.onlyWithEpg = !!s.onlyWithEpg;
    s.onlyWithBackup = !!s.onlyWithBackup;
    s.hideGeoBlocked = !!s.hideGeoBlocked;
    s.epgOffsetMinutes = Number.isFinite(Number(s.epgOffsetMinutes)) ? Math.max(-720, Math.min(720, Math.round(Number(s.epgOffsetMinutes)))) : 0;
    s.maxQuality = ['auto','1080','720','480','360'].includes(String(s.maxQuality)) ? String(s.maxQuality) : 'auto';
    s.weakNetworkMode = !!s.weakNetworkMode;
    if (Number(s.resourcePolicyVersion || 0) < 2) {
      // Apply safer defaults once for existing installs; users may still disable the saver.
      s.batterySaver = true;
      s.timeshiftMode = 'off';
      s.resourcePolicyVersion = 2;
    }
    s.batterySaver = !!s.batterySaver;
    s.adaptiveQuality = s.adaptiveQuality !== false;
    s.preferredAudioLang = String(s.preferredAudioLang || '').trim().toLowerCase().slice(0, 12);
    s.audioLanguagesByChannel = window.SubtitleTrackPolicy.normalizeSubtitleLanguagePreferences(s.audioLanguagesByChannel);
    s.videoFitMode = window.VideoFitPolicy.normalizeVideoFitMode(s.videoFitMode);
    s.videoFitByChannel = window.VideoFitPolicy.normalizeVideoFitPreferences(s.videoFitByChannel);
    s.defaultVolume = window.ChannelVolumePolicy.normalizeVolume(s.defaultVolume);
    s.volumeByChannel = window.ChannelVolumePolicy.normalizeVolumePreferences(s.volumeByChannel);
    s.playbackEnginesByChannel = window.ChannelPlaybackEnginePolicy.normalizePreferences(s.playbackEnginesByChannel);
    s.keyboardShortcuts = window.KeyboardShortcutPolicy.normalizeBindings(s.keyboardShortcuts);
    s.preferredSubtitleLang = window.SubtitleTrackPolicy.normalizeSubtitleLanguage(s.preferredSubtitleLang || 'off');
    s.subtitleLanguagesByChannel = window.SubtitleTrackPolicy.normalizeSubtitleLanguagePreferences(s.subtitleLanguagesByChannel);
    s.subtitleDelayByChannel = window.SubtitleTrackPolicy.normalizeSubtitleDelayPreferences(s.subtitleDelayByChannel);
    s.subtitleSizesByChannel = window.SubtitleTrackPolicy.normalizeSubtitleSizePreferences(s.subtitleSizesByChannel);
    s.reminderLeadSeconds = window.ReminderCalendarPolicy.normalizeReminderLeadSeconds(s.reminderLeadSeconds);
    s.subtitleSize = window.SubtitleTrackPolicy.normalizeSubtitleSize(s.subtitleSize);
    s.subtitleDelayMs = window.SubtitleTrackPolicy.normalizeSubtitleDelay(s.subtitleDelayMs);
    s.kidsMode = !!s.kidsMode;
    s.parentalEnabled = !!s.parentalEnabled;
    s.antiLagMode = !!s.antiLagMode;
    s.dscpWmm = s.dscpWmm !== false;
    s.wifiPerfLock = !!s.wifiPerfLock;
    s.pauseBgDuringPlayback = s.pauseBgDuringPlayback !== false;
    s.smartMirrorQos = s.smartMirrorQos !== false;
    s.preferIpv4 = !!s.preferIpv4;
    // Older releases exposed 15/30-minute "disk" modes, but HLS.js only retained
    // those segments in the MediaSource buffer (RAM). Migrate them to the safe default.
    s.timeshiftMode = ['off', 'ram'].includes(String(s.timeshiftMode)) ? String(s.timeshiftMode) : 'off';
    if (s.antiLagMode) { s.weakNetworkMode = true; s.pauseBgDuringPlayback = true; s.smartMirrorQos = true; if (s.buffer === 'high') s.buffer = 'low'; }
    state.settings = s;

    // normalize state maps
    state.channelRenames = state.channelRenames && typeof state.channelRenames === 'object' ? state.channelRenames : {};
    state.pinnedChannels = state.pinnedChannels && typeof state.pinnedChannels === 'object' ? state.pinnedChannels : {};
    // Older builds stored the player's Pin button on the favorite itself.
    for (const favorite of Object.values(state.favorites || {})) {
      if (!favorite || !favorite.pinned) continue;
      if (favorite.key) state.pinnedChannels[favorite.key] = true;
      delete favorite.pinned;
    }
    state.lockedGroups = state.lockedGroups && typeof state.lockedGroups === 'object' ? state.lockedGroups : {};
    state.lockedChannels = state.lockedChannels && typeof state.lockedChannels === 'object' ? state.lockedChannels : {};
    state.reminders = Array.isArray(state.reminders) ? state.reminders.slice(0, 200) : [];
    state.keywordAlerts = Array.isArray(state.keywordAlerts) ? state.keywordAlerts.slice(0, 50) : [];
    state.profiles = Array.isArray(state.profiles) && state.profiles.length ? state.profiles : [{id:'default',name:'Default'}];
    state.activeProfileId = state.activeProfileId || 'default';
    if (!state.profiles.some(profile => profile.id === state.activeProfileId)) state.activeProfileId = state.profiles[0].id;
    const knownProfileIds = new Set(state.profiles.map(profile => profile.id));
    const safeProfileData = Object.create(null);
    if (state.profileData && typeof state.profileData === 'object' && !Array.isArray(state.profileData)) {
      for (const [id, data] of Object.entries(state.profileData).slice(0, 10)) {
        if (knownProfileIds.has(id) && data && typeof data === 'object' && !Array.isArray(data)) safeProfileData[id] = data;
      }
    }
    state.profileData = safeProfileData;
    state.countryFilter = state.countryFilter || '__all__';
    state.qualityFilter = state.qualityFilter || '__all__';
    state.channelHealth = state.channelHealth && typeof state.channelHealth === 'object' ? state.channelHealth : {};
    // Drop legacy multi-view state from older desktop builds.
    delete state.multiView;
  }

  let libVlcAvailable = false;
  let libVlcRuntimeBundled = false;
  let libVlcStatusReason = 'not-initialized';
  let libVlcStatusRevision = -1;
  let libVlcIsPlaying = false;
  let libVlcMuted = false;
  let libVlcAttemptCounter = 0;
  let activeLibVlcAttemptId = '';
  let lastLibVlcAttemptId = '';

  function isPlaybackActive() {
    if (state.playing && state.playing.activeEngine === 'libvlc') return !!libVlcIsPlaying;
    try {
      const v = el && el.video;
      return !!(v && !v.paused && !v.ended);
    } catch(_) { return false; }
  }
  function shouldPauseBackgroundWork() {
    return !!(state.settings && (state.settings.pauseBgDuringPlayback || state.settings.antiLagMode) && isPlaybackActive());
  }
  function notifyPlaybackActive(active) {
    try {
      if (window.desktopAPI && window.desktopAPI.setPlaybackActive) {
        window.desktopAPI.setPlaybackActive(!!active).catch(()=>{});
      }
    } catch(_) {}
  }
  function applyNetworkPreferencesToDesktop() {
    try {
      if (window.desktopAPI && window.desktopAPI.setNetworkPreferences) {
        window.desktopAPI.setNetworkPreferences({
          preferIpv4: !!state.settings.preferIpv4,
          wifiPerfLock: !!state.settings.wifiPerfLock,
          dscpWmm: !!state.settings.dscpWmm,
          playbackActive: isPlaybackActive(),
        }).catch(()=>{});
      }
    } catch(_) {}
  }

  async function pickBestMirrorIndex(channel, candidates) {
    const sources = (candidates && candidates.length ? candidates : (channel && channel.sources)) || [];
    if (sources.length <= 1 || !state.settings || !state.settings.smartMirrorQos) return 0;
    // Predict from local playback history and explicitly requested health checks only.
    // Do not probe the network automatically during channel selection.
    const ranked = sources.map((source, index) => {
      const history = (state.playbackAttempts || []).filter(attempt => attempt.channelKey === channel.key &&
        attempt.sourceIndex === index && ['playing','failed'].includes(attempt.status)).slice(-8);
      const successes = history.filter(attempt => attempt.status === 'playing');
      const failures = history.filter(attempt => attempt.status === 'failed');
      const currentBuffer = String(state.settings.buffer || 'medium');
      const bufferSuccesses = successes.filter(attempt => attempt.bufferMode === currentBuffer);
      const startupSamples = bufferSuccesses.length ? bufferSuccesses : successes;
      const startupMs = startupSamples.length ? startupSamples.reduce((sum, attempt) => sum + (Number(attempt.durationMs) || 0), 0) / startupSamples.length : 1600;
      const failureRatio = history.length ? failures.length / history.length : 0;
      const bandwidthSamples = successes.map(attempt => Number(attempt.bandwidthBps)).filter(value => Number.isFinite(value) && value > 0);
      const avgBandwidth = bandwidthSamples.length ? bandwidthSamples.reduce((sum,value)=>sum+value,0)/bandwidthSamples.length : 0;
      const bandwidthPenalty = avgBandwidth ? Math.max(0, 500 - Math.min(500, avgBandwidth / 10000)) : 0;
      const manual = state.channelHealth && state.channelHealth[channel.key];
      const healthSample = manual && Date.now() - Number(manual.checkedAt || 0) < 24 * 3600000 &&
        Array.isArray(manual.mirrors) ? manual.mirrors.find(item => item.sourceIndex === index) : null;
      const latency = healthSample && healthSample.status === 'ok' ? Number(healthSample.latencyMs) || 1800 : 1800;
      const score = latency * 0.4 + startupMs * 0.35 + bandwidthPenalty + failureRatio * 4500 + (history.length ? 0 : 500);
      return { index, score, historyCount: history.length };
    }).sort((a,b) => a.score - b.score || a.index - b.index);
    const best = ranked[0];
    if (best) logEvent('info', `Local QoS chose mirror ${best.index+1}/${sources.length} (${best.historyCount} playback samples; no network probe)`);
    return best ? best.index : 0;
  }

  function applyAntiLagRuntime() {
    // Desktop-feasible anti-lag/network runtime actions:
    // - prefer-IPv4 is applied in main process via DNS default order.
    // - wifi perf lock uses powerSaveBlocker while playback is active.
    // - pause-bg-during-playback is enforced by shouldPauseBackgroundWork().
    // - DSCP/WMM is best-effort on desktop: no direct socket DSCP API in Electron renderer;
    //   we apply the desktop equivalents (background throttling + low-latency HLS config).
    // - smart mirror QoS is used when selecting/failing over sources.
    applyNetworkPreferencesToDesktop();
    notifyPlaybackActive(isPlaybackActive());
    // If anti-lag got toggled on, nudge active HLS config on next play; for current playback just log.
    if (state.settings.antiLagMode) {
      logEvent('info', 'Anti-lag mode active (low buffer, bg pause, fast failover/QoS).');
    }
  }

  function applySettingsToUI() {
    normalizeSettings();
    const s = state.settings;
    const root = document.documentElement;
    const body = document.body;

    // Theme base
    const smartRecommendations = document.getElementById('settingSmartRecommendations');
    if (smartRecommendations) smartRecommendations.checked = s.smartRecommendations !== false;
    const recommendationFeedback = document.getElementById('settingRecommendationFeedback');
    if (recommendationFeedback) recommendationFeedback.checked = s.recommendationFeedbackEnabled !== false;
    const periodicHealthReport = document.getElementById('settingPeriodicHealthReport');
    if (periodicHealthReport) periodicHealthReport.checked = !!s.periodicHealthReport;
    root.dataset.theme = s.theme;
    root.dataset.accent = s.accent;
    body.classList.toggle('compact', !!s.compact);
    body.classList.toggle('low-data', !!s.lowData);

    const fs = String(s.fontSize || '15');
    root.style.setProperty('--base-font-size', fs + 'px');
    body.style.fontSize = fs + 'px';

    // Theme colors
    const themes = {
      dark: {
        bg:'#07131f', bg2:'#0b1a2a', panel:'#102235', panel2:'#132a40', panelSoft:'#18344d',
        line:'#234059', lineStrong:'#315775', text:'#ebf5ff', muted:'#93aaca',
        shadow:'0 18px 40px rgba(0,0,0,0.28)', bodyBg:''
      },
      midnight: {
        bg:'#0a0b1a', bg2:'#11132a', panel:'#171a33', panel2:'#1c2040', panelSoft:'#232852',
        line:'#2d3566', lineStrong:'#3e4a86', text:'#eef0ff', muted:'#a3a9d1',
        shadow:'0 18px 40px rgba(0,0,0,0.32)', bodyBg:''
      },
      ocean: {
        bg:'#061a24', bg2:'#082230', panel:'#0d2b3a', panel2:'#123446', panelSoft:'#184459',
        line:'#22536a', lineStrong:'#2f6f8b', text:'#eaf8ff', muted:'#96b9ca',
        shadow:'0 18px 40px rgba(0,0,0,0.30)', bodyBg:''
      },
      emerald: {
        bg:'#071a16', bg2:'#0a231d', panel:'#102d26', panel2:'#153832', panelSoft:'#1b4740',
        line:'#245a51', lineStrong:'#2f7a6d', text:'#ecfffb', muted:'#96c9bf',
        shadow:'0 18px 40px rgba(0,0,0,0.30)', bodyBg:''
      },
      light: {
        bg:'#eef4fb', bg2:'#f8fbff', panel:'#ffffff', panel2:'#f4f8fd', panelSoft:'#edf3fa',
        line:'#d7e3f1', lineStrong:'#b8ccdf', text:'#152235', muted:'#5e7188',
        shadow:'0 18px 40px rgba(17,35,56,0.10)', bodyBg:'linear-gradient(180deg, #f7fbff 0%, #eaf2fb 100%)'
      },
      amoled: {
        bg:'#000000', bg2:'#050505', panel:'#0a0a0a', panel2:'#121212', panelSoft:'#1a1a1a',
        line:'#2a2a2a', lineStrong:'#3a3a3a', text:'#f5f5f5', muted:'#a0a0a0',
        shadow:'0 18px 40px rgba(0,0,0,0.45)', bodyBg:'#000000'
      }
    };
    const t = themes[s.theme] || themes.dark;
    root.style.setProperty('--bg', t.bg);
    root.style.setProperty('--bg2', t.bg2);
    root.style.setProperty('--panel', t.panel);
    root.style.setProperty('--panel-2', t.panel2);
    root.style.setProperty('--panel-soft', t.panelSoft);
    root.style.setProperty('--line', t.line);
    root.style.setProperty('--line-strong', t.lineStrong);
    root.style.setProperty('--text', t.text);
    root.style.setProperty('--muted', t.muted);
    root.style.setProperty('--shadow', t.shadow);
    body.style.background = t.bodyBg || '';

    const accents = {
      cyan:   { a:'#43d3c2', glow:'rgba(67,211,194,0.14)',  border:'rgba(67,211,194,0.35)' },
      violet: { a:'#a78bfa', glow:'rgba(167,139,250,0.14)', border:'rgba(167,139,250,0.35)' },
      blue:   { a:'#60a5fa', glow:'rgba(96,165,250,0.14)',  border:'rgba(96,165,250,0.35)' },
      green:  { a:'#4ade80', glow:'rgba(74,222,128,0.14)',  border:'rgba(74,222,128,0.35)' },
      amber:  { a:'#ffb454', glow:'rgba(255,180,84,0.14)',  border:'rgba(255,180,84,0.35)' },
      rose:   { a:'#fb7185', glow:'rgba(251,113,133,0.14)', border:'rgba(251,113,133,0.35)' },
      red:    { a:'#f87171', glow:'rgba(248,113,113,0.14)', border:'rgba(248,113,113,0.35)' },
    };
    const ac = accents[s.accent] || accents.violet;
    root.style.setProperty('--accent', ac.a);
    root.style.setProperty('--accent-glow', ac.glow);
    root.style.setProperty('--accent-border', ac.border);

    // Sync controls
    if (el.settingTheme) el.settingTheme.value = s.theme;
    if (el.settingAccent) el.settingAccent.value = s.accent;
    if (el.settingFontSize) el.settingFontSize.value = s.fontSize;
    if (el.settingCompact) el.settingCompact.checked = !!s.compact;
    if (el.settingBuffer) el.settingBuffer.value = s.buffer;
    if (el.settingPlaybackEngine) el.settingPlaybackEngine.value = s.playbackEngine || 'auto';
    if (el.settingAutoNextMirror) el.settingAutoNextMirror.checked = !!s.autoFailover;
    if (el.settingResume) el.settingResume.checked = !!s.resume;
    if (el.settingLowData) el.settingLowData.checked = !!s.lowData;
    if (el.settingAutoRefresh) el.settingAutoRefresh.value = String(s.autoRefreshHours);
    if (el.settingShowHidden) el.settingShowHidden.checked = !!s.showHidden;
    const byId = (id)=>document.getElementById(id);
    const sv = (id,val)=>{ const n=byId(id); if(n) n.value=String(val); };
    const sc = (id,val)=>{ const n=byId(id); if(n) n.checked=!!val; };
    sv('settingViewMode', s.viewMode || 'list');
    sc('settingShowChNo', s.showChannelNumbers !== false);
    sc('settingOnlyEpg', !!s.onlyWithEpg);
    sc('settingHideGeo', !!s.hideGeoBlocked);
    sv('settingEpgOffset', s.epgOffsetMinutes || 0);
    sv('settingMaxQuality', s.maxQuality || 'auto');
    sc('settingWeakNetwork', !!s.weakNetworkMode);
    sc('settingBatterySaver', !!s.batterySaver);
    sc('settingAdaptiveQuality', s.adaptiveQuality !== false);
    sc('settingAntiLag', !!s.antiLagMode);
    sc('settingDscpWmm', !!s.dscpWmm);
    sc('settingWifiPerfLock', !!s.wifiPerfLock);
    sc('settingPauseBg', !!s.pauseBgDuringPlayback);
    sc('settingSmartMirrorQos', !!s.smartMirrorQos);
    sc('settingPreferIpv4', !!s.preferIpv4);
    sv('settingTimeshift', s.timeshiftMode || 'off');
    sv('settingPrefAudio', s.preferredAudioLang || '');
    sv('settingPrefSub', s.preferredSubtitleLang || 'off');
    sv('settingVideoFitDefault', s.videoFitMode || 'contain');
    applyVideoFitForCurrentChannel();
    applyChannelPlaybackEngineChoice();
    sv('settingDefaultVolume', s.defaultVolume);
    if (el.settingDefaultVolumeValue) el.settingDefaultVolumeValue.value = `${s.defaultVolume}%`;
    applyVolumeForCurrentChannel();
    sv('settingReminderLeadSeconds', s.reminderLeadSeconds || 30);
    sv('settingSubtitleSize', s.subtitleSize || 'normal');
    updateChannelSubtitleSizeControl();
    sv('settingSubtitleDelay', s.subtitleDelayMs || 0);
    if (el.settingSubtitleDelayValue) el.settingSubtitleDelayValue.value = `${s.subtitleDelayMs || 0} ms`;
    updateChannelSubtitleDelayControl();
    applySubtitleStyle();
    sc('settingKidsMode', !!s.kidsMode);
    sc('settingParentalEnabled', !!s.parentalEnabled);
    sc('settingNotifyPlaylistChanges', s.notifyPlaylistChanges !== false);
    if (el.sortSelect) el.sortSelect.value = state.sortBy || 'default';
    if (el.viewModeSelect) el.viewModeSelect.value = s.viewMode || 'list';
    if (el.filterOnlyEpg) el.filterOnlyEpg.checked = !!s.onlyWithEpg;
    if (el.filterOnlyBackup) el.filterOnlyBackup.checked = !!s.onlyWithBackup;
    if (el.filterHideGeo) el.filterHideGeo.checked = !!s.hideGeoBlocked;
    if (el.filterFavoritesOnly) el.filterFavoritesOnly.checked = !!state.favoritesOnly;
    if (el.countryFilterSelect) el.countryFilterSelect.value = state.countryFilter || '__all__';
    if (el.qualityFilterSelect) el.qualityFilterSelect.value = state.qualityFilter || '__all__';
    if (el.btnAudioOnly) el.btnAudioOnly.classList.toggle('active', !!state.audioOnly);
    document.body.classList.toggle('audio-only', !!state.audioOnly);
    document.body.classList.toggle('battery-saver', !!s.batterySaver);
    document.body.classList.toggle('weak-network', !!s.weakNetworkMode);
    // view mode class on list
    if (el.channelList) {
      el.channelList.classList.toggle('grid-view', s.viewMode === 'grid');
      el.channelList.classList.toggle('compact-view', s.viewMode === 'compact');
    }
  }

  function getMaxQualityHeight() {
    const v = String((state.settings && state.settings.maxQuality) || 'auto');
    if (v === '1080') return 1080;
    if (v === '720') return 720;
    if (v === '480') return 480;
    if (v === '360') return 360;
    return 0;
  }

  function getEffectiveMaxQualityHeight() {
    const configured = getMaxQualityHeight();
    if (state.settings && state.settings.batterySaver) return configured ? Math.min(configured, 720) : 720;
    if (configured) return configured;
    if (state.settings && state.settings.antiLagMode) return 1080;
    return 0;
  }

  function getHlsConfig() {
    const settings = state.settings || {};
    const antiLag = !!settings.antiLagMode;
    const buffer = window.BufferProfilePolicy.getHlsBufferConfig({
      profile: settings.buffer,
      weakNetwork: !!settings.weakNetworkMode,
      lowData: !!settings.lowData,
      antiLag,
      batterySaver: !!settings.batterySaver,
      timeshiftMode: settings.timeshiftMode,
    });
    const effectiveCap = getEffectiveMaxQualityHeight();
    return {
      enableWorker: true,
      lowLatencyMode: buffer.lowLatencyMode,
      ...buffer.hlsOptions,
      manifestLoadingRetryDelay: 500,
      levelLoadingRetryDelay: 500,
      fragLoadingRetryDelay: 500,
      startLevel: antiLag ? 0 : -1,
      abrEwmaDefaultEstimate: antiLag ? 800000 : (buffer.weakNetwork ? 1000000 : undefined),
      capLevelToPlayerSize: !effectiveCap,
      ...(effectiveCap ? { capLevelToPlayerSize: false } : {}),
    };
  }

  function packTitle(pack) {
    if (!pack) return '';
    return state.lang === 'fa' ? (pack.titleFa || pack.titleEn) : (pack.titleEn || pack.titleFa);
  }
  function packSubtitle(pack) {
    if (!pack) return '';
    return state.lang === 'fa' ? (pack.subtitleFa || pack.subtitleEn) : (pack.subtitleEn || pack.subtitleFa);
  }

  // ---------------------------------------------------------------------------
  // M3U parsing
  // ---------------------------------------------------------------------------
  const ALLOWED_SCHEMES = ['http://', 'https://', 'rtsp://', 'rtmp://', 'udp://', 'rtp://'];

  function isAllowedStreamUrl(url) {
    const u = String(url || '').trim().toLowerCase();
    return ALLOWED_SCHEMES.some(s => u.startsWith(s));
  }

  function stripBidi(s) {
    return String(s || '').replace(/[\u200E\u200F\u202A-\u202E\u2066-\u2069]/g, '').trim();
  }

  function safeHttpUrl(value) {
    const raw = String(value || '').trim();
    if (!raw || /[\s\u0000-\u001f\u007f]/.test(raw)) return '';
    try {
      const url = new URL(raw);
      if ((url.protocol !== 'http:' && url.protocol !== 'https:') || !url.hostname || url.username || url.password) return '';
      // Validate with URL but keep the playlist's original query bytes/order intact (signed URLs).
      return raw;
    } catch (_) {
      return '';
    }
  }

  function safeMediaSourceUrl(value) {
    const safeUrl = safeHttpUrl(value);
    if (!safeUrl) return '';
    try {
      const parsed = new URL(safeUrl);
      if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return '';
      // Use a parsed, scheme-checked URL for the native media element sink.
      return parsed.href;
    } catch (_) {
      return '';
    }
  }

  // The browser engines cannot open these; only the embedded libVLC engine can.
  function libVlcOnlyUrl(value) {
    const raw = String(value || '').trim();
    if (!/^(?:rtsp|rtmp|udp|rtp):\/\/[^\s\u0000-\u001f\u007f]+$/i.test(raw)) return '';
    try { return new URL(raw).host ? raw : ''; } catch (_) { return ''; }
  }

  function streamHeaderOverrideKey(source) {
    const bytes = new TextEncoder().encode(String(source && source.url || ''));
    let hash = 14695981039346656037n;
    for (const byte of bytes) {
      hash ^= BigInt(byte);
      hash = BigInt.asUintN(64, hash * 1099511628211n);
    }
    return `url64-${hash.toString(16).padStart(16, '0')}`;
  }

  function cleanStreamHeaderValue(value, maxLength) {
    return String(value ?? '').replace(/[\x00-\x1f\x7f]/g, '').trim().slice(0, maxLength);
  }

  function normalizeStreamHeaderUrl(value, originOnly = false) {
    const raw = cleanStreamHeaderValue(value, 2048);
    if (!raw) return '';
    if (/\s/.test(raw)) return null;
    try {
      const url = new URL(raw);
      if (!['http:', 'https:'].includes(url.protocol) || !url.hostname || url.username || url.password) return null;
      return originOnly ? url.origin : raw;
    } catch (_) {
      return null;
    }
  }

  function getEffectiveStreamHeaders(source) {
    const base = {
      userAgent: cleanStreamHeaderValue(source && source.userAgent, 512),
      referer: cleanStreamHeaderValue(source && source.referer, 2048),
      origin: cleanStreamHeaderValue(source && source.origin, 1024),
    };
    const override = state.streamHeaderOverrides[streamHeaderOverrideKey(source)];
    if (!override) return base;
    return {
      userAgent: override.userAgent,
      referer: override.referer,
      origin: override.origin,
    };
  }

  function sanitizeStreamHeaderOverrides(value) {
    const out = Object.create(null);
    if (!isPlainRecord(value)) return out;
    for (const [key, entry] of Object.entries(value).slice(0, 500)) {
      if (!/^url64-[a-f0-9]{16}$/.test(key) || !isPlainRecord(entry)) continue;
      const referer = normalizeStreamHeaderUrl(entry.referer);
      const origin = normalizeStreamHeaderUrl(entry.origin, true);
      if (referer === null || origin === null) continue;
      out[key] = {
        userAgent: cleanStreamHeaderValue(entry.userAgent, 512),
        referer,
        origin,
      };
    }
    return out;
  }

  function sanitizeLogoUrl(url) {
    return safeHttpUrl(url);
  }

  function cssQuotedUrl(value) {
    const safeUrl = safeHttpUrl(value);
    if (!safeUrl) return '';
    const escaped = safeUrl.replace(/[\\"\u0000-\u001f\u007f]/g, char => `\\${char.codePointAt(0).toString(16)} `);
    return `url("${escaped}")`;
  }

  function parseAttributes(attrPart) {
    const attrs = {};
    const re = /([a-zA-Z0-9_-]+)=(?:"([^"]*)"|'([^']*)')/g;
    let m;
    while ((m = re.exec(attrPart)) !== null) {
      attrs[m[1].toLowerCase()] = m[2] === undefined ? m[3] : m[2];
    }
    return attrs;
  }

  function detectQuality(explicit, title) {
    const exp = String(explicit || '').trim().toUpperCase();
    if (['4K', 'UHD', 'FHD', 'HD', 'SD'].includes(exp)) return exp === 'UHD' ? '4K' : exp;
    const m = String(title || '').match(/\b(2160p|1080p|720p|576p|480p|360p|4K|UHD|FHD|HD|SD)\b/i);
    if (!m) return '';
    const v = m[1].toUpperCase();
    if (v === '2160P' || v === '4K' || v === 'UHD') return '4K';
    if (v === '1080P' || v === 'FHD') return 'FHD';
    if (v === '720P' || v === 'HD') return 'HD';
    if (v === '576P' || v === '480P' || v === '360P' || v === 'SD') return 'SD';
    return '';
  }

  function parseInlineHeaders(value) {
    // Split only at recognized header names so '&' in a Referer query is preserved.
    const input = String(value || '');
    const matcher = /(?:^|[&|])\s*(user-agent|referer|referrer|origin)\s*=/ig;
    const matches = [...input.matchAll(matcher)];
    const out = [];
    for (let i = 0; i < matches.length; i++) {
      const match = matches[i];
      const valueStart = match.index + match[0].length;
      const valueEnd = i + 1 < matches.length ? matches[i + 1].index : input.length;
      const key = match[1];
      const rawValue = input.slice(valueStart, valueEnd).trim();
      const decodedValue = decodeURIComponentSafe(rawValue);
      if (decodedValue) out.push([key, decodedValue]);
    }
    return out;
  }

  function decodeURIComponentSafe(s) {
    try { return decodeURIComponent(s); } catch { return s; }
  }

  function splitPipeUrl(line) {
    const pipeIdx = line.indexOf('|');
    if (pipeIdx <= 0) return { url: line.trim(), ua: '', referer: '', origin: '' };
    const url = line.slice(0, pipeIdx).trim();
    const meta = line.slice(pipeIdx + 1);
    let ua = '', referer = '', origin = '';
    // Common formats: "User-Agent=..." or key=value&key2=value2
    const pairs = parseInlineHeaders(meta);
    for (const [k, v] of pairs) {
      const lk = k.toLowerCase();
      if (lk === 'user-agent') ua = v;
      else if (lk === 'referer' || lk === 'referrer') referer = v;
      else if (lk === 'origin') origin = v;
    }
    // Sometimes it's just a raw UA string after pipe (rare)
    if (!ua && !referer && !origin && meta && !meta.includes('=')) {
      ua = meta.trim();
    }
    return { url, ua, referer, origin };
  }

  function* parseM3uChunks(text, yieldEveryLines = 0) {
    const input = String(text || '');
    if (window.ImportAdapterAPI) window.ImportAdapterAPI.assertTextInput('m3u', input);
    const lines = input.replace(/^\uFEFF/, '').split(/\r?\n/);
    const entries = [];
    let pendingExtinf = null;
    let playlistEpgUrl = '';
    let ua = '';
    let referer = '';
    let origin = '';
    let extGroup = '';

    for (let i = 0; i < lines.length; i++) {
      if (yieldEveryLines > 0 && i > 0 && i % yieldEveryLines === 0) yield i;
      const line = lines[i].trim();
      if (!line) continue;
      if (line.toUpperCase().startsWith('#EXTM3U')) {
        // Capture playlist-level EPG hints (url-tvg / x-tvg-url)
        try {
          const attrs = parseAttributes(line.slice(7));
          const epgUrl = (attrs['url-tvg'] || attrs['x-tvg-url'] || attrs['tvg-url'] || '').trim();
          if (epgUrl && /^https?:\/\//i.test(epgUrl)) playlistEpgUrl = epgUrl;
        } catch (_) {}
        continue;
      }

      if (line.toUpperCase().startsWith('#EXTINF:')) {
        pendingExtinf = line.slice(8);
        extGroup = '';
        ua = '';
        referer = '';
        origin = '';
        continue;
      }

      if (line.toUpperCase().startsWith('#EXTVLCOPT:')) {
        const opt = line.slice(11).trim();
        const eq = opt.indexOf('=');
        if (eq > 0) {
          const k = opt.slice(0, eq).trim().toLowerCase();
          const v = opt.slice(eq + 1).trim();
          if (k === 'http-user-agent') ua = v;
          else if (k === 'http-referrer' || k === 'http-referer') referer = v;
          else if (k === 'http-origin') origin = v;
        }
        continue;
      }

      if (line.toUpperCase().startsWith('#EXTGRP:')) {
        extGroup = line.slice(8).trim();
        continue;
      }

      if (line.toUpperCase().startsWith('#KODIPROP:')) {
        const prop = line.slice(10).trim();
        const eq = prop.indexOf('=');
        if (eq > 0) {
          const k = prop.slice(0, eq).trim().toLowerCase();
          const v = prop.slice(eq + 1).trim();
          if (k === 'inputstream.adaptive.stream_headers' || k === 'inputstream.adaptive.manifest_headers') {
            for (const [hk, hv] of parseInlineHeaders(v)) {
              const lhk = hk.toLowerCase();
              if (lhk === 'user-agent' && !ua) ua = hv;
              else if ((lhk === 'referer' || lhk === 'referrer') && !referer) referer = hv;
              else if (lhk === 'origin' && !origin) origin = hv;
            }
          }
        }
        continue;
      }

      if (line.startsWith('#')) continue;

      if (pendingExtinf !== null) {
        const split = splitPipeUrl(line);
        const cleanUrl = split.url;
        if (isAllowedStreamUrl(cleanUrl)) {
          const ext = pendingExtinf;
          // Find title comma (not inside quotes)
          let commaIdx = -1;
          let quote = '';
          for (let c = 0; c < ext.length; c++) {
            const ch = ext[c];
            if (quote) { if (ch === quote) quote = ''; }
            else if (ch === '"' || (ch === "'" && ext[c - 1] === '=')) quote = ch;
            else if (ch === ',') { commaIdx = c; break; }
          }
          const attrPart = commaIdx >= 0 ? ext.slice(0, commaIdx) : ext;
          const rawTitle = commaIdx >= 0 ? ext.slice(commaIdx + 1).trim() : '';
          const attrs = parseAttributes(attrPart);
          const title = stripBidi(rawTitle || attrs['tvg-name'] || 'Channel');
          const tvgId = String(attrs['tvg-id'] || '').trim();
          const tvgName = stripBidi(String(attrs['tvg-name'] || '').trim());
          const originalTvgId = String(attrs['x-original-tvg-id'] || '').trim();
          const group = stripBidi(attrs['group-title'] || extGroup) || 'Other';
          const logoUrl = sanitizeLogoUrl(String(attrs['tvg-logo'] || '').trim());
          const number = attrs['tvg-chno'] ? parseInt(attrs['tvg-chno'], 10) : null;
          const quality = detectQuality(attrs['tvg-quality'] || '', title);
          const country = String(attrs['tvg-country'] || '').trim().toLowerCase();
          const language = String(attrs['tvg-language'] || '').trim().toLowerCase();

          if (window.ImportAdapterAPI) window.ImportAdapterAPI.assertRecordCount('m3u', entries.length + 1);
          entries.push({
            name: title,
            group,
            tvgId,
            tvgName,
            originalTvgId,
            logoUrl,
            country,
            language,
            quality,
            number: Number.isFinite(number) ? number : null,
            url: cleanUrl,
            userAgent: ua || split.ua || '',
            referer: referer || split.referer || '',
            origin: origin || split.origin || '',
            geoBlocked: attrs['x-geo'] === '1',
            not24x7: attrs['x-not24x7'] === '1',
            drmFlag: attrs['x-drm'] === '1',
            isNew: attrs['x-new'] === '1',
          });
        }
        pendingExtinf = null;
        ua = ''; referer = ''; origin = '';
      }
    }
    // Commit playlist-level metadata only after the complete input passed parser limits.
    if (playlistEpgUrl && entries.length > 0) {
      state._pendingEpgUrl = playlistEpgUrl;
      if (state.epg) state.epg.playlistUrl = playlistEpgUrl;
    }
    return entries;
  }

  function parseM3u(text) {
    const parser = parseM3uChunks(text);
    let step = parser.next();
    while (!step.done) step = parser.next();
    return step.value;
  }

  async function parseM3uAsync(text, linesPerChunk = 4000) {
    const parser = parseM3uChunks(text, linesPerChunk);
    let step = parser.next();
    while (!step.done) {
      // Let Electron paint loading/settings UI and process input between large
      // playlist chunks instead of monopolizing the renderer for seconds.
      await new Promise(resolve => setTimeout(resolve, 0));
      step = parser.next();
    }
    return step.value;
  }

  function stableId(raw) {
    const s = String(raw || '').trim().toLowerCase();
    if (!s) return '';
    // keep it simple and stable
    return s.replace(/[^a-z0-9._:-]+/g, '');
  }

  function nameKey(name) {
    return normalizeText(name).replace(/\s+/g, ' ').trim();
  }

  function playlistEntryIdentity(entry) {
    const id = stableId(entry.originalTvgId || entry.tvgId);
    if (id) return 'id:' + id;
    const name = nameKey(entry.name || entry.tvgName);
    return name ? `name:${entry.country || 'xx'}:${name}` : '';
  }

  async function indexPlaylistEntries(text) {
    const byIdentity = new Map();
    for (const entry of await parseM3uAsync(text)) {
      const identity = playlistEntryIdentity(entry);
      if (!identity) continue;
      const matches = byIdentity.get(identity) || [];
      matches.push(entry);
      byIdentity.set(identity, matches);
    }
    return byIdentity;
  }

  async function comparePlaylistText(previousText, currentText) {
    const [previous, current] = await Promise.all([
      indexPlaylistEntries(previousText), indexPlaylistEntries(currentText),
    ]);
    let added = 0, removed = 0, updated = 0;
    const changes = [];
    const identities = new Set([...previous.keys(), ...current.keys()]);
    for (const identity of identities) {
      const oldEntries = previous.get(identity) || [];
      const newEntries = current.get(identity) || [];
      const addedCount = Math.max(0, newEntries.length - oldEntries.length);
      const removedCount = Math.max(0, oldEntries.length - newEntries.length);
      added += addedCount;
      removed += removedCount;
      for (let i = oldEntries.length; i < newEntries.length && changes.length < 200; i++) {
        changes.push({ type: 'added', name: newEntries[i].name || newEntries[i].tvgName || 'Channel', detail: '' });
      }
      for (let i = newEntries.length; i < oldEntries.length && changes.length < 200; i++) {
        changes.push({ type: 'removed', name: oldEntries[i].name || oldEntries[i].tvgName || 'Channel', detail: '' });
      }
      const shared = Math.min(oldEntries.length, newEntries.length);
      for (let i = 0; i < shared; i++) {
        const fields = [];
        if (oldEntries[i].url !== newEntries[i].url) fields.push(state.lang === 'fa' ? 'منبع تغییر کرد' : 'source changed');
        if (oldEntries[i].quality !== newEntries[i].quality) fields.push(state.lang === 'fa' ? 'کیفیت تغییر کرد' : 'quality changed');
        if (oldEntries[i].name !== newEntries[i].name) fields.push(state.lang === 'fa' ? 'نام تغییر کرد' : 'name changed');
        if (!fields.length) continue;
        updated++;
        // The list is capped for display; the totals always cover the whole playlist.
        if (changes.length < 200) changes.push({ type: 'updated', name: newEntries[i].name || newEntries[i].tvgName || 'Channel', detail: fields.join(', ') });
      }
    }
    return { added, removed, updated, changes };
  }

  function announcePlaylistChanges(summary) {
    if (!summary) return;
    state.lastPlaylistChanges = summary;
    renderPlaylistChanges();
    if (!state.settings.notifyPlaylistChanges || !(summary.added + summary.removed + summary.updated)) return;
    const locale = state.lang === 'fa' ? 'fa-IR' : 'en-US';
    const count = value => Number(value).toLocaleString(locale);
    const message = state.lang === 'fa'
      ? `تغییرات پلی‌لیست: ${count(summary.added)} افزوده، ${count(summary.removed)} حذف، ${count(summary.updated)} تغییر کیفیت/لینک`
      : `Playlist changes: ${count(summary.added)} added, ${count(summary.removed)} removed, ${count(summary.updated)} quality/link updates`;
    showToast(message, 'good');
    logEvent('info', `Playlist changes detected: +${summary.added}, -${summary.removed}, updated ${summary.updated}`);
  }

  function renderPlaylistChanges() {
    const output = document.getElementById('playlistChangeReport');
    if (!output) return;
    const fa = state.lang === 'fa';
    const summary = state.lastPlaylistChanges;
    output.replaceChildren();
    if (!summary) {
      output.textContent = fa ? 'پس از تازه‌سازی پلی‌لیست، خلاصهٔ آخرین تغییرها اینجا نمایش داده می‌شود.' : 'Refresh a playlist to see its latest change summary here.';
      return;
    }
    const select = document.getElementById('playlistChangeFilter');
    const filter = select ? select.value : 'all';
    const counts = document.createElement('p');
    counts.className = 'muted-note';
    counts.textContent = fa
      ? `افزوده: ${summary.added} · حذف‌شده: ${summary.removed} · به‌روزشده: ${summary.updated}`
      : `Added: ${summary.added} · Removed: ${summary.removed} · Updated: ${summary.updated}`;
    output.appendChild(counts);
    const rows = (summary.changes || []).filter(item => filter === 'all' || item.type === filter).slice(0, 100);
    if (!rows.length) {
      const empty = document.createElement('div');
      empty.className = 'muted-note';
      empty.textContent = fa ? 'موردی در این دسته نیست.' : 'No items in this category.';
      output.appendChild(empty);
      return;
    }
    for (const item of rows) {
      const row = document.createElement('div');
      row.className = `playlist-change-row ${item.type}`;
      const label = item.type === 'added' ? (fa ? 'افزوده شد' : 'Added')
        : item.type === 'removed' ? (fa ? 'حذف شد' : 'Removed') : (fa ? 'به‌روزرسانی' : 'Updated');
      row.textContent = `${label}: ${item.name}${item.detail ? ` · ${item.detail}` : ''}`;
      output.appendChild(row);
    }
  }

  function makeSource(entry, label, isBackup) {
    return {
      url: entry.url,
      label,
      quality: entry.quality || '',
      userAgent: entry.userAgent || '',
      referer: entry.referer || '',
      origin: entry.origin || '',
      isBackup: !!isBackup,
    };
  }

  function buildChannelsWithMirrors(packId, primaryEntries, altEntries, backupEntries) {
    const channels = [];
    const byKey = new Map(); // key -> channel
    const byId = new Map();   // stableId -> [keys]
    const byName = new Map(); // mirror nameKey -> [keys]
    const byChno = new Map(); // number -> [keys]
    const seenKeys = new Set();

    // Android treats resolution-only suffixes as alternatives, but keeps
    // regional feeds such as @East and @West distinct. These helpers are for
    // mirror lookup only: the persisted channel keys below still use stableId
    // and nameKey exactly as before.
    const qualityVariant = /^(?:sd|hd|fhd|uhd|4k|\d{3,4}p)$/i;

    function mirrorStableId(raw) {
      const value = String(raw || '').trim().toLowerCase();
      if (!value) return '';
      const at = value.indexOf('@');
      const base = at >= 0 ? value.slice(0, at) : value;
      const variant = at >= 0 ? value.slice(at + 1).trim() : '';
      const normalizedBase = stableId(base).replace(/\.gb$/, '.uk');
      if (!normalizedBase || !variant || qualityVariant.test(variant)) return normalizedBase;
      const normalizedVariant = stableId(variant);
      return normalizedVariant ? `${normalizedBase}@${normalizedVariant}` : normalizedBase;
    }

    function hasRegionalVariant(raw) {
      const value = String(raw || '').trim().toLowerCase();
      const at = value.indexOf('@');
      if (at < 0) return false;
      const variant = value.slice(at + 1).trim();
      return !!variant && !qualityVariant.test(variant);
    }

    function hasRegionalIdentity(entry) {
      return hasRegionalVariant(entry.tvgId) || hasRegionalVariant(entry.originalTvgId);
    }

    function mirrorNameKey(name) {
      const original = String(name || '').trim();
      let cleaned = original.replace(/[\u200E\u200F\u202A-\u202E\u2066-\u2069]/g, '');
      let previous;
      do {
        previous = cleaned;
        cleaned = cleaned.replace(
          /\s*(?:\[(?:جایگزین|backup|alt|geo-blocked|not 24\/7)[^\]]*\]|\((?:2160p|1080p|720p|576p|480p|360p|4k|uhd|fhd|hd|sd)[^)]*\))/gi,
          '',
        ).trim();
      } while (cleaned !== previous);
      // Android folds punctuation and spacing when comparing mirror names.
      return nameKey(cleaned || original).replace(/[^\p{L}\p{N}]+/gu, '');
    }

    function addIndex(map, k, v) {
      if (!k) return;
      const arr = map.get(k);
      if (arr) arr.push(v);
      else map.set(k, [v]);
    }

    primaryEntries.forEach((entry, idx) => {
      const id = stableId(entry.originalTvgId || entry.tvgId);
      const nk = nameKey(entry.name);
      const baseKey = id ? `id:${id}` : (nk ? `name:${(entry.country||'xx')}:${nk}` : `idx:${idx}`);
      // Number repeats by occurrence, not by position: favorites, locks and renames are stored by key
      // and must survive other channels being added or removed above this one.
      let key = baseKey;
      for (let copy = 2; seenKeys.has(key); copy++) key = `${baseKey}#${copy}`;
      seenKeys.add(key);

      const primarySource = makeSource(entry, state.lang === 'fa' ? 'اصلی · Primary' : 'Primary', false);
      const channel = {
        key,
        packId,
        number: entry.number,
        name: entry.name,
        group: entry.group || 'Other',
        tvgId: entry.tvgId || '',
        tvgName: entry.tvgName || '',
        originalTvgId: entry.originalTvgId || '',
        logoUrl: entry.logoUrl || '',
        country: entry.country || '',
        language: entry.language || '',
        quality: entry.quality || '',
        sources: [primarySource],
        sortOrder: idx,
      };
      channels.push(channel);
      byKey.set(key, channel);

      const sid = mirrorStableId(entry.tvgId);
      const osid = mirrorStableId(entry.originalTvgId);
      if (sid) addIndex(byId, sid, key);
      if (osid && osid !== sid) addIndex(byId, osid, key);
      const mirrorNk = mirrorNameKey(entry.name);
      if (mirrorNk && mirrorNk.length >= 3) addIndex(byName, mirrorNk, key);
      // Keep the old name index as a fallback for names whose punctuation was
      // normalized differently by older Desktop playlists.
      if (nk && nk.length >= 3 && nk !== mirrorNk) addIndex(byName, nk, key);
      if (Number.isFinite(entry.number)) addIndex(byChno, entry.number, key);
    });

    function resolveTargets(entry) {
      const sid = mirrorStableId(entry.tvgId);
      const osid = mirrorStableId(entry.originalTvgId);
      const idMatches = [...new Set([...(byId.get(sid) || []), ...(byId.get(osid) || [])])];
      if (idMatches.length > 0) {
        if (Number.isFinite(entry.number) && idMatches.length > 1) {
          const chnoKeys = new Set(byChno.get(entry.number) || []);
          const exact = idMatches.filter(k => chnoKeys.has(k));
          if (exact.length > 0) return exact;
        }
        return idMatches;
      }
      const mirrorNk = mirrorNameKey(entry.name);
      const legacyNk = nameKey(entry.name);
      const nameKeys = [...new Set([mirrorNk, legacyNk])].filter(nk => nk && nk.length >= 3);
      if (Number.isFinite(entry.number) && nameKeys.length) {
        const chnoMatches = byChno.get(entry.number) || [];
        const nameMatches = new Set();
        for (const nk of nameKeys) {
          for (const key of byName.get(nk) || []) nameMatches.add(key);
        }
        // A regional feed must match its own ID. Never let the name/number
        // fallback collapse @East, @West, or another distinct regional feed
        // into the base channel (or into one another).
        const both = chnoMatches.filter(key => {
          if (!nameMatches.has(key) || hasRegionalIdentity(entry)) return false;
          const target = byKey.get(key);
          return target && !hasRegionalIdentity(target);
        });
        if (both.length > 0) return both;
      }
      return [];
    }

    function attachMirrors(entries, labelPrefix, isBackup) {
      for (const entry of entries) {
        const targets = resolveTargets(entry);
        if (!targets.length) continue;
        for (const targetKey of targets) {
          const ch = byKey.get(targetKey);
          if (!ch) continue;
          if (ch.sources.length >= 8) continue;
          if (ch.sources.some(s => s.url === entry.url)) continue;
          const n = ch.sources.length + 1;
          const label = `${labelPrefix} #${n}`;
          ch.sources.push(makeSource(entry, label, isBackup));
        }
      }
    }

    attachMirrors(altEntries, state.lang === 'fa' ? 'جایگزین · Alt' : 'Alt', false);
    attachMirrors(backupEntries, state.lang === 'fa' ? 'پشتیبان · Backup' : 'Backup', true);

    return channels;
  }

  // ---------------------------------------------------------------------------
  // Fetching
  // ---------------------------------------------------------------------------
  function candidateUrls(relativePath) {
    const clean = String(relativePath || '').replace(/^\/+/, '');
    if (!clean) return [];
    // same as Android: pages then raw for playlists
    if (clean.startsWith('epg/')) return [PAGES_BASE + clean];
    return [PAGES_BASE + clean, RAW_BASE + clean];
  }

  function repositoryRequestFromUrl(rawUrl) {
    try {
      const url = new URL(rawUrl);
      let source = '';
      let relativePath = '';
      if (url.protocol !== 'https:' || url.username || url.password || url.hash) return null;
      if (url.hostname === '4kings6114.github.io' && url.pathname.startsWith('/IPTV/')) {
        source = 'pages';
        relativePath = url.pathname.slice('/IPTV/'.length);
      } else if (url.hostname === 'raw.githubusercontent.com' && url.pathname.startsWith('/4kings6114/IPTV/main/')) {
        source = 'raw';
        relativePath = url.pathname.slice('/4kings6114/IPTV/main/'.length);
      } else return null;
      if (!relativePath || relativePath.split('/').some(part => !part || part === '.' || part === '..' || !/^[A-Za-z0-9._-]+$/.test(part))) return null;
      let cacheBust = '';
      for (const [key, value] of url.searchParams) {
        if (key !== '_refresh' || cacheBust || !/^\d{1,16}$/.test(value)) return null;
        cacheBust = value;
      }
      return { source, path: relativePath, cacheBust };
    } catch (_) { return null; }
  }

  function repositoryRequestTimeout(source, timeoutMs) {
    // The Pages mirror is a quick first attempt; on a slow route Raw is tried
    // after at most five seconds instead of waiting out both full timeouts.
    return source === 'pages' ? Math.min(Number(timeoutMs) || PLAYLIST_REQUEST_TIMEOUT_MS, 5000) : timeoutMs;
  }

  function repositoryDiagnostic(stage, source, kind, statusCode, elapsedMs, errorCode = '') {
    return {
      stage: String(stage || 'repository').slice(0, 24),
      source: source === 'raw' ? 'raw' : 'pages',
      kind: String(kind || 'network').slice(0, 24),
      statusCode: Number.isInteger(statusCode) ? statusCode : 0,
      errorCode: /^[A-Z0-9_]{2,40}$/.test(String(errorCode || '')) ? String(errorCode) : '',
      elapsedMs: Math.max(0, Math.min(120000, Math.round(Number(elapsedMs) || 0))),
    };
  }

  function repositoryRequestError(diagnostic, message = 'Repository request failed') {
    const error = new Error(message);
    error.repositoryDiagnostic = diagnostic;
    error.repositoryDiagnostics = [diagnostic];
    return error;
  }

  async function fetchTextRequest(url, timeoutMs = PLAYLIST_REQUEST_TIMEOUT_MS, stage = 'repository') {
    const repoRequest = repositoryRequestFromUrl(url);
    if (!repoRequest) {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), timeoutMs);
      try {
        const res = await fetch(url, { signal: ctrl.signal, cache: 'no-store', redirect: 'follow' });
        if (!res.ok) throw new Error(`HTTP ${res.status} for ${url}`);
        return { text: await res.text(), diagnostic: null };
      } finally { clearTimeout(timer); }
    }

    timeoutMs = repositoryRequestTimeout(repoRequest.source, timeoutMs);
    const startedAt = Date.now();
    try {
      let result;
      if (window.desktopAPI && typeof window.desktopAPI.fetchRepositoryFile === 'function') {
        result = await window.desktopAPI.fetchRepositoryFile({ ...repoRequest, timeoutMs });
      } else {
        const ctrl = new AbortController();
        const timer = setTimeout(() => ctrl.abort(), timeoutMs);
        try {
          const response = await fetch(url, { signal: ctrl.signal, cache: 'no-store', redirect: 'follow' });
          if (!response.ok) result = { ok: false, kind: 'http', statusCode: response.status };
          else result = { ok: true, text: await response.text(), statusCode: response.status };
        } finally { clearTimeout(timer); }
      }
      const diagnostic = repositoryDiagnostic(stage, repoRequest.source,
        result && result.ok ? 'ok' : result && result.kind || 'network',
        result && result.statusCode, result && result.elapsedMs || Date.now() - startedAt, result && result.errorCode);
      if (!result || !result.ok || typeof result.text !== 'string') {
        throw repositoryRequestError(diagnostic, 'Repository request did not complete');
      }
      return { text: result.text, diagnostic };
    } catch (error) {
      if (error && error.repositoryDiagnostic) throw error;
      const message = String(error && error.name || '').toLowerCase() === 'aborterror' ? 'timeout' : 'network';
      throw repositoryRequestError(repositoryDiagnostic(stage, repoRequest.source, message, 0, Date.now() - startedAt));
    }
  }

  function compactRepositoryDiagnostics(items) {
    const seen = new Set();
    const result = [];
    for (const item of Array.isArray(items) ? items : []) {
      if (!item) continue;
      const key = [item.stage, item.source, item.kind, item.statusCode || 0].join('|');
      if (seen.has(key)) continue;
      seen.add(key);
      result.push(item);
    }
    return result.slice(-12);
  }

  function formatRepositoryDiagnostic(item) {
    const fa = state.lang === 'fa';
    const source = item.source === 'raw' ? 'GitHub Raw' : 'GitHub Pages';
    const stageNames = {
      publication: fa ? 'فراداده' : 'manifest',
      primary: fa ? 'فهرست اصلی' : 'main playlist',
      alternate: fa ? 'فهرست جایگزین' : 'alternates',
      backup: fa ? 'فهرست پشتیبان' : 'backup',
      'build-summary': fa ? 'خلاصهٔ ساخت' : 'build summary',
      'connection-test': fa ? 'آزمون اتصال' : 'connection test',
    };
    const kindNames = {
      ok: fa ? 'موفق' : 'OK', http: fa ? `HTTP ${item.statusCode || 0}` : `HTTP ${item.statusCode || 0}`,
      timeout: fa ? 'مهلت تمام شد' : 'timeout', dns: 'DNS', tls: 'TLS', network: fa ? 'خطای شبکه' : 'network error',
      redirect: fa ? 'تغییر مسیر مسدود شد' : 'redirect blocked', 'too-large': fa ? 'فایل بیش‌ازحد بزرگ' : 'file too large',
      integrity: fa ? 'تطبیق صحت ناموفق' : 'integrity mismatch', invalid: fa ? 'پاسخ نامعتبر' : 'invalid response',
    };
    const elapsed = `${Math.round(item.elapsedMs || 0)} ms`;
    const code = /^[A-Z0-9_]{2,40}$/.test(String(item.errorCode || '')) ? ` (${item.errorCode})` : '';
    return `${stageNames[item.stage] || item.stage} · ${source}: ${kindNames[item.kind] || item.kind}${code} · ${elapsed}`;
  }

  function countM3uEntries(text) {
    const lines = String(text || '').replace(/^\uFEFF/, '').split(/\r?\n/);
    const firstLine = lines.find(line => line.trim());
    if (!firstLine) throw new Error('Playlist is empty');
    if (!firstLine.trim().toUpperCase().startsWith('#EXTM3U')) throw new Error('Invalid M3U header');
    let awaitingUrl = false;
    let count = 0;
    for (const rawLine of lines) {
      const line = rawLine.trim();
      if (!line) continue;
      if (line.toUpperCase().startsWith('#EXTINF:')) {
        if (awaitingUrl) throw new Error('Playlist contains an incomplete entry');
        awaitingUrl = true;
      } else if (awaitingUrl && !line.startsWith('#')) {
        count++;
        awaitingUrl = false;
      }
    }
    if (awaitingUrl || count === 0) throw new Error('Playlist has no complete channel entries');
    return count;
  }

  async function validatePublishedPlaylist(text, relativePath, manifest) {
    const channelCount = countM3uEntries(text);
    const path = String(relativePath || '').replace(/^\/+/, '');
    const record = manifest && manifest.files && manifest.files[path];
    if (!record) return { channelCount, revision: manifest && manifest.revision || '' };
    if (!Number.isInteger(record.bytes) || record.bytes < 1 || record.bytes > 20 * 1024 * 1024 ||
        !Number.isInteger(record.channels) || record.channels < 1 ||
        typeof record.sha256 !== 'string' || !/^[a-f0-9]{64}$/i.test(record.sha256)) {
      throw new Error('Invalid playlist integrity metadata: ' + path);
    }
    const encoded = new TextEncoder().encode(String(text));
    if (encoded.byteLength !== record.bytes) throw new Error('Playlist size does not match publication manifest: ' + path);
    if (!globalThis.crypto || !globalThis.crypto.subtle) throw new Error('SHA-256 verification is unavailable');
    const digest = await globalThis.crypto.subtle.digest('SHA-256', encoded);
    const actualHash = Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
    if (actualHash !== record.sha256.toLowerCase()) throw new Error('Playlist checksum does not match publication manifest: ' + path);
    if (channelCount !== record.channels) throw new Error('Playlist channel count does not match publication manifest: ' + path);
    return { channelCount, revision: manifest.revision || '' };
  }

  // Returns the cached body only when it is byte-identical to the latest
  // publication for this path, so the caller can skip re-downloading it.
  // Any doubt (no manifest record, no digest, checksum mismatch) fails closed
  // and the file is downloaded normally.
  async function freshCachedTextOrNull(text, relativePath, manifest) {
    if (!text || !manifest || !manifest.files) return null;
    const record = manifest.files[String(relativePath || '').replace(/^\/+/, '')];
    if (!record || typeof record.sha256 !== 'string' || !/^[a-f0-9]{64}$/i.test(record.sha256)) return null;
    try {
      await validatePublishedPlaylist(text, relativePath, manifest);
      return String(text);
    } catch (_) {
      return null;
    }
  }

  async function fetchPublicationManifest(force = false, diagnostics = []) {
    const cached = publicationManifestCache;
    if (!force && cached.value && Date.now() - cached.ts < MANIFEST_CACHE_TTL_MS) return cached.value;
    for (const url of candidateUrls('publication.json')) {
      const requestUrl = force ? `${url}${url.includes('?') ? '&' : '?'}_refresh=${Date.now()}` : url;
      try {
        const repoRequest = repositoryRequestFromUrl(requestUrl);
        const request = await fetchTextRequest(requestUrl, repositoryRequestTimeout(repoRequest && repoRequest.source, MANIFEST_REQUEST_TIMEOUT_MS), 'publication');
        if (request.diagnostic) diagnostics.push(request.diagnostic);
        const parsed = JSON.parse(request.text);
        if (!parsed || parsed.schema_version !== 1 || typeof parsed.revision !== 'string' ||
            !parsed.revision || !parsed.files || typeof parsed.files !== 'object' || Array.isArray(parsed.files)) {
          const invalid = repositoryDiagnostic('publication', repositoryRequestFromUrl(requestUrl)?.source, 'invalid', 200, request.diagnostic && request.diagnostic.elapsedMs);
          diagnostics.push(invalid);
          throw repositoryRequestError(invalid, 'Repository publication metadata is invalid');
        }
        publicationManifestCache = { value: parsed, ts: Date.now() };
        return parsed;
      } catch (error) {
        if (error && error.repositoryDiagnostic) diagnostics.push(...error.repositoryDiagnostics.filter(item => !diagnostics.includes(item)));
        else {
          const request = repositoryRequestFromUrl(requestUrl);
          if (request) diagnostics.push(repositoryDiagnostic('publication', request.source, 'invalid', 0, 0));
        }
      }
    }
    // A previously verified manifest can still validate the local playlist if
    // the metadata endpoints are temporarily unavailable.
    if (cached.value) return cached.value;
    return null;
  }

  async function fetchTextWithFallback(relativePath, timeoutMs = PLAYLIST_REQUEST_TIMEOUT_MS, options = {}) {
    const urls = candidateUrls(relativePath);
    const attempts = [];
    let lastErr = null;
    const stage = options.stage || (/alternatives/i.test(relativePath) ? 'alternate' : /backup/i.test(relativePath) ? 'backup' : 'primary');
    for (const url of urls) {
      const requestUrl = options.cacheBust
        ? `${url}${url.includes('?') ? '&' : '?'}_refresh=${Date.now()}`
        : url;
      try {
        const repoRequest = repositoryRequestFromUrl(requestUrl);
        const request = await fetchTextRequest(requestUrl, repositoryRequestTimeout(repoRequest && repoRequest.source, timeoutMs), stage);
        if (request.diagnostic) attempts.push(request.diagnostic);
        if (!request.text || !request.text.trim()) throw repositoryRequestError(
          repositoryDiagnostic(stage, repositoryRequestFromUrl(requestUrl)?.source, 'invalid', 200, request.diagnostic && request.diagnostic.elapsedMs),
          'Repository returned an empty file');
        if (/\.m3u$/i.test(String(relativePath || ''))) {
          try { await validatePublishedPlaylist(request.text, relativePath, options.manifest || null); }
          catch (_) {
            attempts.push(repositoryDiagnostic(stage, repositoryRequestFromUrl(requestUrl)?.source, 'integrity', 200, request.diagnostic && request.diagnostic.elapsedMs));
            throw repositoryRequestError(attempts[attempts.length - 1], 'Repository playlist integrity validation failed');
          }
        }
        if (Array.isArray(options.diagnostics)) options.diagnostics.push(...attempts);
        return { text: request.text, url: requestUrl, diagnostics: attempts };
      } catch (error) {
        lastErr = error;
        if (error && Array.isArray(error.repositoryDiagnostics)) attempts.push(...error.repositoryDiagnostics);
        else {
          const request = repositoryRequestFromUrl(requestUrl);
          if (request) attempts.push(repositoryDiagnostic(stage, request.source, 'network', 0, 0));
        }
      }
    }
    const error = lastErr || new Error('Repository request failed');
    error.repositoryDiagnostics = attempts.slice(-4);
    if (Array.isArray(options.diagnostics)) options.diagnostics.push(...attempts);
    throw error;
  }

  async function fetchText(url, timeoutMs = PLAYLIST_REQUEST_TIMEOUT_MS) {
    return (await fetchTextRequest(url, timeoutMs, 'repository')).text;
  }

  const BUILD_META_CACHE_KEY = '4kings_desktop_build_meta_v1';

  function readBuildMetaCache() {
    try {
      const raw = localStorage.getItem(BUILD_META_CACHE_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed.sha256 === 'string' && parsed.meta && typeof parsed.meta === 'object') return parsed;
    } catch (_) { /* no usable cache */ }
    return null;
  }

  function storeBuildMetaCache(sha256, meta) {
    try { localStorage.setItem(BUILD_META_CACHE_KEY, JSON.stringify({ sha256, meta })); } catch (_) {}
  }

  async function fetchBuildMeta() {
    // Read build_summary.json / publication.json like the Android app, for sync info.
    // When the publication manifest digest for build_summary.json matches the
    // body downloaded by an earlier refresh, reuse the stored fields instead
    // of downloading the summary again. Any doubt falls back to a download.
    try {
      const manifest = await fetchPublicationManifest(false);
      const record = manifest && manifest.artifacts && typeof manifest.artifacts === 'object'
        ? manifest.artifacts['build_summary.json'] : null;
      if (record && typeof record.sha256 === 'string' && /^[a-f0-9]{64}$/i.test(record.sha256)) {
        const cached = readBuildMetaCache();
        if (cached && cached.sha256 === record.sha256.toLowerCase()) return cached.meta;
      }
    } catch (_) { /* download as before */ }
    const candidates = [
      PAGES_BASE + 'build_summary.json',
      RAW_BASE + 'build_summary.json',
    ];
    for (const url of candidates) {
      try {
        const text = await fetchText(url, 12000);
        const j = JSON.parse(text);
        if (j && typeof j === 'object') {
          const meta = {
            generatedAt: j.generated_at || j.generatedAt || '',
            channels: Number.isFinite(j.channels) ? j.channels : null,
            total: j.total || null,
            source: url,
          };
          try { storeBuildMetaCache(await sha256Hex(text), meta); } catch (_) {}
          return meta;
        }
      } catch (_) { /* try next */ }
    }
    // Fallback: publication.json
    const pubCandidates = [PAGES_BASE + 'publication.json', RAW_BASE + 'publication.json'];
    for (const url of pubCandidates) {
      try {
        const text = await fetchText(url, 12000);
        const j = JSON.parse(text);
        if (j && typeof j === 'object') {
          return { generatedAt: '', channels: null, revision: j.revision || '', source: url };
        }
      } catch (_) { /* try next */ }
    }
    return null;
  }

  function formatBuildMetaShort(meta) {
    if (!meta) return '';
    const parts = [];
    if (meta.generatedAt) {
      try {
        const d = new Date(meta.generatedAt);
        if (!Number.isNaN(d.getTime())) {
          const locale = state.lang === 'fa' ? 'fa-IR' : 'en-US';
          parts.push(d.toLocaleString(locale, { year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }));
        }
      } catch (_) { /* ignore */ }
    }
    if (Number.isFinite(meta.channels)) {
      parts.push((state.lang === 'fa' ? 'کانال‌ها: ' : 'channels: ') + meta.channels.toLocaleString(state.lang === 'fa' ? 'fa-IR' : 'en-US'));
    }
    return parts.join(' · ');
  }

  async function showLatestBuildChanges() {
    const box = document.getElementById('buildChangesLog');
    if (box) box.textContent = state.lang==='fa' ? 'در حال دریافت...' : 'Loading...';
    const urls = [
      'https://4kings6114.github.io/IPTV/publication/build_summary.json',
      'https://raw.githubusercontent.com/4kings6114/IPTV/main/build_summary.json',
      'https://4kings6114.github.io/IPTV/build_summary.json'
    ];
    let data = null;
    for (const url of urls) {
      try {
        const res = await fetch(url, { cache: 'no-store', signal: AbortSignal.timeout(12000) });
        if (!res.ok) continue;
        data = await res.json();
        if (data) break;
      } catch (_) {}
    }
    if (!data) {
      if (box) box.textContent = state.lang==='fa' ? 'دریافت تغییرات ناموفق بود.' : 'Failed to load build changes.';
      return;
    }
    const changes = (data && data.changes && typeof data.changes === 'object') ? data.changes : {};
    const pickList = (...keys) => {
      for (const k of keys) {
        const v = k.split('.').reduce((o,kk)=> (o && o[kk] !== undefined ? o[kk] : undefined), data);
        if (Array.isArray(v)) return v;
      }
      return [];
    };
    const lines = [];
    const fmtItem = (x) => {
      if (typeof x === 'string') return x;
      if (!x || typeof x !== 'object') return String(x);
      return x.name || x.title || x.channel || x.id || JSON.stringify(x);
    };
    const pushList = (label, arr) => {
      if (!Array.isArray(arr) || arr.length === 0) return;
      lines.push(`${label} (${arr.length}):`);
      arr.slice(0, 100).forEach(x => lines.push(' - ' + fmtItem(x)));
      if (arr.length > 100) lines.push(` ... +${arr.length-100} more`);
    };
    lines.push(`Generated: ${data.generatedAt || data.generated_at || '—'}`);
    lines.push(`Channels: ${data.channels || data.total_channels || '—'}`);
    const recovered = pickList('changes.recovered_channels', 'recovered_channels', 'recoveredChannels');
    const added = pickList('changes.added_channels', 'added_channels', 'addedChannels');
    const removed = pickList('changes.removed_channels', 'removed_channels', 'removedChannels');
    const upgraded = pickList('changes.quality_changes', 'upgraded', 'url_changes');
    pushList(state.lang==='fa' ? 'بازیابی شده' : 'Recovered', recovered);
    pushList(state.lang==='fa' ? 'اضافه شده' : 'Added', added);
    pushList(state.lang==='fa' ? 'حذف شده' : 'Removed', removed);
    pushList(state.lang==='fa' ? 'تغییر کیفیت/لینک' : 'Quality/URL changes', upgraded);
    if (lines.length <= 2) lines.push(state.lang==='fa' ? 'تغییر قابل نمایشی پیدا نشد.' : 'No detailed change list found.');
    if (box) box.textContent = lines.join('\n');
    logEvent('info', 'Build summary loaded');
  }

  async function refreshBuildMeta() {
    try {
      const meta = await fetchBuildMeta();
      if (meta) {
        state.buildMeta = meta;
        updateSyncStatusLine();
      }
    } catch (_) { /* ignore */ }
  }

  function updateSyncStatusLine() {
    const meta = state.buildMeta;
    const metaText = formatBuildMetaShort(meta);
    if (metaText) {
      el.sidebarStatus.textContent = (state.lang === 'fa' ? 'آخرین آپدیت: ' : 'Updated: ') + metaText;
    }
  }

  function summarizePlaylistLoadError(error) {
    const raw = String(error && error.message || error || '').toLowerCase();
    const diagnostics = error && Array.isArray(error.repositoryDiagnostics) ? error.repositoryDiagnostics : [];
    const kinds = new Set(diagnostics.map(item => item.kind));
    const fa = state.lang === 'fa';
    if (kinds.has('integrity') || /checksum|sha-256|integrity|publication manifest|does not match/.test(raw)) {
      return fa ? 'اعتبارسنجی نسخهٔ مخزن موفق نبود؛ فایل تازه اعمال نشد.' : 'Repository integrity validation failed; new data was not applied.';
    }
    if (kinds.has('timeout') || /abort|timeout|timed out/.test(raw)) {
      return fa ? 'پاسخ مخزن در مهلت تعیین‌شده نرسید.' : 'The repository did not respond before the timeout.';
    }
    if (kinds.has('dns')) return fa ? 'نام میزبان مخزن در DNS پیدا نشد؛ DNS یا فیلتر شبکه را بررسی کنید.' : 'The repository host could not be resolved; check DNS or network filtering.';
    if (kinds.has('tls')) return fa ? 'اتصال امن TLS به مخزن برقرار نشد؛ ساعت سیستم و گواهی شبکه را بررسی کنید.' : 'A secure TLS connection to the repository failed; check system time and network certificates.';
    if (kinds.has('http') || /http \d{3}/.test(raw)) {
      const status = diagnostics.find(item => item.statusCode)?.statusCode;
      return fa ? `مخزن پاسخ HTTP ${status || 'خطا'} داد؛ مسیر جایگزین هم بررسی شد.` : `The repository returned HTTP ${status || 'error'}; its fallback was also tried.`;
    }
    if (kinds.has('network')) return fa ? 'ارتباط شبکه با مخزن برقرار نشد؛ پروکسی، فایروال یا اتصال را بررسی کنید.' : 'A network connection to the repository failed; check proxy, firewall, or connectivity.';
    if (kinds.has('too-large')) return fa ? 'فایل مخزن از حد مجاز بزرگ‌تر بود؛ دریافت متوقف شد.' : 'The repository file exceeded the allowed size; download was stopped.';
    if (/m3u|playlist|channel entries|empty/.test(raw) || kinds.has('invalid')) {
      return fa ? 'فایل دریافتی پلی‌لیست معتبر یا کامل نبود.' : 'The downloaded playlist was invalid or incomplete.';
    }
    return fa ? 'دریافت از مخزن ناموفق بود؛ جزئیات امن اتصال را در وضعیت همگام‌سازی ببینید.' : 'Could not refresh from the repository; see the safe sync diagnostics.';
  }

  function playlistSourceLabel(host) {
    if (host === '4kings6114.github.io') return state.lang === 'fa' ? 'GitHub Pages' : 'GitHub Pages';
    if (host === 'raw.githubusercontent.com') return state.lang === 'fa' ? 'GitHub Raw' : 'GitHub Raw';
    return host || (state.lang === 'fa' ? 'نامشخص' : 'Unknown');
  }

  function renderPlaylistSyncStatus() {
    const box = document.getElementById('playlistConnectionStatus');
    const testBox = document.getElementById('repositoryTestResult');
    const fa = state.lang === 'fa';
    const sync = state.playlistSync;
    if (testBox) {
      if (!state.repositoryTest) {
        testBox.textContent = fa ? 'آزمون فقط فرادادهٔ مخزن را می‌خواند؛ هیچ لینکی از کانال‌ها بررسی نمی‌شود.'
          : 'The test reads repository metadata only; no channel or stream URLs are checked.';
      } else {
        const testLines = [state.repositoryTest.running
          ? (fa ? 'آزمون اتصال مخزن در حال اجراست…' : 'Repository connection test is running…')
          : (fa ? 'نتیجهٔ آخرین آزمون اتصال:' : 'Last repository test:')];
        if (Array.isArray(state.repositoryTest.diagnostics)) state.repositoryTest.diagnostics.forEach(item => testLines.push(formatRepositoryDiagnostic(item)));
        testBox.textContent = testLines.join('\n');
      }
      testBox.className = 'diag-log playlist-sync-status ' +
        (state.repositoryTest && !state.repositoryTest.running && state.repositoryTest.diagnostics.some(item => item.kind !== 'ok') ? 'warn' : '');
    }
    if (!box) return;
    const lines = [];
    if (!sync) lines.push(fa ? 'هنوز وضعیت همگام‌سازی ثبت نشده است.' : 'No playlist sync status recorded yet.');
    if (!sync) {
      box.textContent = lines.join('\n');
      box.className = 'diag-log playlist-sync-status ' + (state.repositoryTest && !state.repositoryTest.running && state.repositoryTest.diagnostics.some(item => item.kind !== 'ok') ? 'warn' : '');
      return;
    }
    const labels = {
      online: fa ? 'همگام‌سازی آنلاین موفق' : 'Online sync successful',
      'online-degraded': fa ? 'فهرست اصلی دریافت شد؛ برخی آینه‌ها در دسترس نبودند' : 'Main playlist loaded; some mirrors were unavailable',
      refreshing: fa ? 'در حال همگام‌سازی' : 'Sync in progress',
      'local-cache': fa ? 'آفلاین — استفاده از کش محلی' : 'Offline — using local cache',
      'stale-current': fa ? 'تازه‌سازی ناموفق — فهرست جاری حفظ شد' : 'Refresh failed — current playlist kept',
      error: fa ? 'دریافت پلی‌لیست ناموفق' : 'Playlist download failed',
      'custom-source': fa ? 'منبع دلخواه بارگذاری شد' : 'Custom source loaded',
      'local-file': fa ? 'فایل محلی بارگذاری شد' : 'Local file loaded',
      xtream: fa ? 'حساب Xtream همگام شد' : 'Xtream account synced',
      'xtream-cache': fa ? 'حساب Xtream از کش اخیر بارگذاری شد' : 'Xtream account loaded from the recent cache',
      'xtream-offline': fa ? 'سرور Xtream در دسترس نبود — فهرست ذخیره‌شده نمایش داده شد' : 'Xtream server unreachable — showing the saved list',
    };
    lines.push(labels[sync.kind] || (fa ? 'وضعیت همگام‌سازی' : 'Sync status'));
    if (sync.sourceHost) lines.push((fa ? 'مسیر: ' : 'Endpoint: ') + playlistSourceLabel(sync.sourceHost));
    if (sync.revision) lines.push((fa ? 'نسخهٔ مخزن: ' : 'Repository revision: ') + sync.revision.slice(0, 12));
    if (Number.isInteger(sync.verifiedCount) && Number.isInteger(sync.fileCount)) {
      lines.push(fa
        ? `فایل‌های تأییدشده با SHA-256: ${sync.verifiedCount}/${sync.fileCount}`
        : `Files verified by SHA-256: ${sync.verifiedCount}/${sync.fileCount}`);
    }
    if (Number.isInteger(sync.availableFiles) && Number.isInteger(sync.fileCount) && sync.availableFiles < sync.fileCount) {
      lines.push(fa ? `فایل‌های دریافت‌شده: ${sync.availableFiles}/${sync.fileCount}؛ برخی لینک‌های جایگزین فعلاً در دسترس نیستند.`
        : `Files received: ${sync.availableFiles}/${sync.fileCount}; some alternate playlists were unavailable.`);
    }
    if (sync.at) {
      const when = new Date(sync.at);
      if (!Number.isNaN(when.getTime())) lines.push((fa ? 'آخرین نسخهٔ بارگذاری‌شده: ' : 'Loaded at: ') + when.toLocaleString(fa ? 'fa-IR' : 'en-US'));
    }
    if (sync.refreshing) lines.push(fa ? 'در حال بررسی نسخهٔ تازه؛ فهرست فعلی و پخش دست‌نخورده می‌مانند.' : 'Checking for an update; the current list and playback stay in place.');
    if (sync.mirrorsPending) lines.push(fa ? 'فهرست اصلی آماده است؛ دریافت آینه‌ها در پس‌زمینه ادامه دارد.' : 'Main list is ready; mirror files are still downloading in the background.');
    if (sync.error) lines.push((fa ? 'جزئیات: ' : 'Details: ') + sync.error);
    if (Array.isArray(sync.diagnostics) && sync.diagnostics.length) {
      lines.push(fa ? 'جزئیات امن درخواست‌ها:' : 'Safe request diagnostics:');
      sync.diagnostics.slice(-8).forEach(item => lines.push(formatRepositoryDiagnostic(item)));
    }
    box.textContent = lines.join('\n');
    const warning = ['error', 'stale-current', 'online-degraded'].includes(sync.kind) ||
      (state.repositoryTest && !state.repositoryTest.running && state.repositoryTest.diagnostics.some(item => item.kind !== 'ok'));
    box.className = 'diag-log playlist-sync-status ' + (warning ? 'warn' : sync.kind === 'online' ? 'good' : '');
  }

  async function loadPack(pack, options = {}) {
    const force = !!options.force;
    const isCurrentLoad = () => options.generation == null || options.generation === state.packLoadGeneration;
    const cached = state.packCache.get(pack.id);
    const now = Date.now();
    const memoryFresh = !force && cached && (now - cached.ts) < 10 * 60 * 1000 && cached.channels.length > 0;
    const previousCache = memoryFresh ? null : await loadCachedPackText(pack.id);
    const previousText = previousCache && previousCache.text || '';
    if (memoryFresh) {
      if (isCurrentLoad()) {
        state.playlistSync = cached.sync || state.playlistSync;
        renderPlaylistSyncStatus();
      }
      return cached.channels;
    }

    // The parser sets this again if the playlist names its own TV guide.
    if (state.epg && isCurrentLoad()) state.epg.playlistUrl = '';

    // Custom/local source
    if (pack._custom) {
      const channels = await loadCustomPack(pack);
      const epgUrl = state.epg.playlistUrl;
      const refreshedCache = await loadCachedPackText(pack.id);
      if (previousText && refreshedCache && refreshedCache.text) announcePlaylistChanges(await comparePlaylistText(previousText, refreshedCache.text));
      const sync = { kind: pack._local ? 'local-file' : 'custom-source', packId: pack.id, at: Date.now(), verifiedCount: 0, fileCount: 1 };
      if (isCurrentLoad()) {
        state.playlistSync = sync;
        renderPlaylistSyncStatus();
      }
      state.packCache.set(pack.id, { channels, ts: now, sync, epgUrl });
      return channels;
    }

    const diagnostics = [];
    const manifest = await fetchPublicationManifest(force, diagnostics);
    const fetchOptions = { cacheBust: force, manifest, diagnostics };
    let primaryRes;
    const cachedPrimaryText = await freshCachedTextOrNull(previousText, pack.path, manifest);
    if (cachedPrimaryText) {
      // The locally stored body is byte-identical to this publication revision,
      // so the playlist file does not need to be downloaded again.
      primaryRes = {
        text: cachedPrimaryText,
        url: previousCache && previousCache.sourceHost ? 'https://' + previousCache.sourceHost + '/' + pack.path : pack.path,
      };
      logEvent('info', 'Playlist already at the latest revision; reusing the validated local copy (' + pack.path + ').');
    }
    try {
      if (!primaryRes) {
        primaryRes = await fetchTextWithFallback(pack.path, PLAYLIST_REQUEST_TIMEOUT_MS, { ...fetchOptions, stage: 'primary' });
      }
    } catch (error) {
      error.repositoryDiagnostics = compactRepositoryDiagnostics([...diagnostics, ...(error.repositoryDiagnostics || [])]);
      throw error;
    }

    const primaryEntries = await parseM3uAsync(primaryRes.text);
    const epgUrl = state.epg.playlistUrl;
    if (primaryEntries.length === 0) throw new Error('Empty playlist');
    const primaryMetadata = manifest && manifest.files && manifest.files[pack.path];
    if (primaryMetadata && primaryEntries.length !== primaryMetadata.channels) throw new Error('Parsed playlist count does not match publication manifest');

    const sourceHost = (() => { try { return new URL(primaryRes.url).hostname; } catch (_) { return ''; } })();
    const baseChannels = buildChannelsWithMirrors(pack.id, primaryEntries, [], []);
    const requestedFiles = [pack.path, pack.alternativesPath, pack.backupPath].filter(Boolean);
    const initialSync = {
      kind: 'online', packId: pack.id, at: Date.now(), sourceHost,
      revision: manifest && manifest.revision || '',
      verifiedCount: primaryMetadata && primaryMetadata.sha256 ? 1 : 0,
      fileCount: requestedFiles.length, availableFiles: 1, mirrorsPending: true,
      diagnostics: compactRepositoryDiagnostics(diagnostics),
    };
    if (isCurrentLoad()) state.playlistSync = initialSync;
    state.packCache.set(pack.id, { channels: baseChannels, ts: now, sync: initialSync, epgUrl });
    await saveCachedPackText(pack.id, primaryRes.text, {
      alternativesText: '', backupText: '', revision: initialSync.revision, sourceHost,
      verified: !!primaryMetadata, verifiedCount: initialSync.verifiedCount, fileCount: requestedFiles.length,
    });
    if (isCurrentLoad()) renderPlaylistSyncStatus();
    if (previousText) announcePlaylistChanges(await comparePlaylistText(previousText, primaryRes.text));

    // The verified primary list is usable now. Fetch the larger mirror bundles
    // asynchronously so a slow optional endpoint cannot hold the first render.
    const fetchMirrorText = (path, cachedText, stage) => {
      if (!path) return Promise.resolve({ text: '' });
      return freshCachedTextOrNull(cachedText, path, manifest).then(fresh => {
        if (fresh) {
          logEvent('info', 'Mirror file already at the latest revision; reusing the validated local copy (' + path + ').');
          return { text: fresh };
        }
        return fetchTextWithFallback(path, PLAYLIST_REQUEST_TIMEOUT_MS, { ...fetchOptions, stage });
      });
    };
    Promise.allSettled([
      fetchMirrorText(pack.alternativesPath, previousCache && previousCache.alternativesText, 'alternate'),
      fetchMirrorText(pack.backupPath, previousCache && previousCache.backupText, 'backup'),
    ]).then(async ([altRes, backupRes]) => {
      const altText = altRes.status === 'fulfilled' ? altRes.value.text : '';
      const backupText = backupRes.status === 'fulfilled' ? backupRes.value.text : '';
      const [altEntries, backupEntries] = await Promise.all([
        altText ? parseM3uAsync(altText) : Promise.resolve([]),
        backupText ? parseM3uAsync(backupText) : Promise.resolve([]),
      ]);
      const channels = buildChannelsWithMirrors(pack.id, primaryEntries, altEntries, backupEntries);
      const fetched = [
        { path: pack.path, ok: true },
        ...(pack.alternativesPath ? [{ path: pack.alternativesPath, ok: !!altText }] : []),
        ...(pack.backupPath ? [{ path: pack.backupPath, ok: !!backupText }] : []),
      ];
      const verifiedCount = fetched.filter(item => item.ok && manifest && manifest.files && manifest.files[item.path] && manifest.files[item.path].sha256).length;
      const finalSync = {
        ...initialSync,
        at: Date.now(),
        verifiedCount,
        availableFiles: fetched.filter(item => item.ok).length,
        mirrorsPending: false,
        diagnostics: compactRepositoryDiagnostics(diagnostics),
      };
      if (fetched.some(item => !item.ok)) finalSync.kind = 'online-degraded';
      state.packCache.set(pack.id, { channels, ts: now, sync: finalSync, epgUrl });
      await saveCachedPackText(pack.id, primaryRes.text, {
        alternativesText: altText, backupText, revision: finalSync.revision, sourceHost,
        verified: !!primaryMetadata, verifiedCount, fileCount: requestedFiles.length,
      });
      if (isCurrentLoad()) {
        state.playlistSync = finalSync;
        renderPlaylistSyncStatus();
        if (typeof options.onEnrichment === 'function') options.onEnrichment(channels, finalSync);
      }
    }).catch(error => {
      if (isCurrentLoad()) {
        state.playlistSync = { ...initialSync, mirrorsPending: false, kind: 'online-degraded',
          diagnostics: compactRepositoryDiagnostics([...diagnostics, ...(error.repositoryDiagnostics || [])]) };
        renderPlaylistSyncStatus();
      }
    });

    return baseChannels;
  }

  async function loadCustomPack(pack) {
    if (pack._xtream) return loadXtreamPack(pack);
    if (pack._localContent) {
      const entries = await parseM3uAsync(pack._localContent);
      if (entries.length === 0) throw new Error('Empty playlist');
      await saveCachedPackText(pack.id, pack._localContent);
      return buildChannelsWithMirrors(pack.id, entries, [], []);
    }
    if (pack._url) {
      let text = await fetchText(pack._url, 25000);
      // The address of a single HLS stream was added instead of a channel list: offer it as one channel.
      if (/^#EXT-X-(?:TARGETDURATION|STREAM-INF|MEDIA-SEQUENCE)/m.test(text)) text = `#EXTM3U\n#EXTINF:-1,${String(pack.titleEn || 'Channel').replace(/[\r\n]/g, ' ')}\n${pack._url}\n`;
      const entries = await parseM3uAsync(text);
      if (entries.length === 0) throw new Error('Empty playlist');
      await saveCachedPackText(pack.id, text);
      return buildChannelsWithMirrors(pack.id, entries, [], []);
    }
    return [];
  }

  // ---------------------------------------------------------------------------
  // Rendering
  // ---------------------------------------------------------------------------
  function getAllPacks() {
    const custom = state.customSources.map(src => ({
      id: src.id,
      path: '',
      category: PackCategory.CUSTOM,
      titleFa: src.name || 'منبع دلخواه',
      titleEn: src.name || 'Custom source',
      subtitleFa: src._local ? 'فایل محلی' : (src.url || ''),
      subtitleEn: src._local ? 'Local file' : (src.url || ''),
      badge: 'M3U',
      p1: '#64748B',
      p2: '#334155',
      _custom: true,
      _url: src.url || '',
      _localContent: src.content || '',
      _local: !!src._local,
    }));
    const xtream = (state.xtreamAccounts || []).map(acc => ({
      id: acc.id,
      path: '',
      category: PackCategory.CUSTOM,
      titleFa: acc.name || xtreamAccountFallbackTitle(acc.server),
      titleEn: acc.name || xtreamAccountFallbackTitle(acc.server),
      subtitleFa: xtreamPackSubtitle(acc),
      subtitleEn: xtreamPackSubtitle(acc),
      badge: '🔑',
      p1: '#7C3AED',
      p2: '#4C1D95',
      _custom: true,
      _xtream: acc.id,
      _url: '',
      _local: false,
    }));
    return [...PACKS, ...custom, ...xtream];
  }

  function getActivePack() {
    return getAllPacks().find(p => p.id === state.activePackId) || PACKS[0];
  }

  function renderPacks() {
    const packs = getAllPacks();
    updateXtreamVodButton();
    const groups = [
      { cat: PackCategory.MAIN, label: t('mainPacks') },
      { cat: PackCategory.PROFILE, label: t('profilePacks') },
      { cat: PackCategory.CATEGORY, label: t('categoryPacks') },
      { cat: PackCategory.REGIONAL, label: t('regionalPacks') },
      { cat: PackCategory.CUSTOM, label: t('customPacks') },
    ];

    let html = '';
    for (const g of groups) {
      const items = packs.filter(p => p.category === g.cat);
      if (items.length === 0) continue;
      html += `<div class="pack-group-label">${escapeHtml(g.label)}</div>`;
      for (const p of items) {
        const active = (state.nav === 'home' && state.activePackId === p.id) ? ' active' : '';
        const title = escapeHtml(packTitle(p));
        const sub = escapeHtml(packSubtitle(p));
        const badge = escapeHtml(p.badge || 'M3U');
        html += `
          <button class="pack-item${active}" data-pack-id="${escapeHtml(p.id)}" title="${sub}">
            <span class="pack-badge" style="--p1:${p.p1};--p2:${p.p2};">${badge}</span>
            <span class="pack-item-text">
              <div class="pack-item-name">${title}</div>
              <div class="pack-item-sub">${sub}</div>
            </span>
          </button>`;
      }
    }
    el.packList.innerHTML = html;

    el.packList.querySelectorAll('[data-pack-id]').forEach(btn => {
      btn.addEventListener('click', () => {
        const id = btn.getAttribute('data-pack-id');
        selectPack(id);
      });
    });
  }

  function renderNav() {
    el.navHome.classList.toggle('active', state.nav === 'home');
    el.navFavorites.classList.toggle('active', state.nav === 'favorites');
    el.navRecent.classList.toggle('active', state.nav === 'recent');
    if (el.navSettings) el.navSettings.classList.toggle('active', state.nav === 'settings');
    const favN = Object.keys(state.favorites).length;
    el.favCount.textContent = String(favN);
  }

  function displayGroupName(name) {
    if (!name) return name;
    if (state.lang !== 'en') return name;
    const raw = String(name || '').trim();
    // Common Persian category names used across 4KingsTV playlists / profiles.
    const map = {
      'همه': 'All',
      'ایران': 'Iran',
      'ایران تی‌وی': 'Iran TV',
      'ایران تی وی': 'Iran TV',
      'ایران زنده': 'Live Iran',
      'شبکه‌های استانی / IRIB': 'Regional / IRIB',
      'شبکه های استانی / IRIB': 'Regional / IRIB',
      'شبکه‌های استانی/IRIB': 'Regional / IRIB',
      'منوتو': 'Manoto',
      'موزیک': 'Music',
      'موسیقی': 'Music',
      'اخبار': 'News',
      'خبری': 'News',
      'علمی': 'Science',
      'ورزشی': 'Sports',
      'ورزش': 'Sports',
      'کودک': 'Kids',
      'کودکان': 'Kids',
      'مذهبی': 'Religious',
      'ترکی': 'Turkish',
      'کردی': 'Kurdish',
      'افغان': 'Afghan',
      'آذری': 'Azeri',
      'بین‌المللی': 'International',
      'بین المللی': 'International',
      'فیلم': 'Movies',
      'سریال': 'Series',
      'فیلم و سریال': 'Movies & Series',
      'عمومی': 'General',
      'سرگرمی': 'Entertainment',
      'مستند': 'Documentary',
      'آموزشی': 'Education',
      'سیاسی': 'Political',
      'اقتصادی': 'Business',
      'فرهنگی': 'Culture',
      'سلامت': 'Health',
      'آشپزی': 'Cooking',
      'گیم': 'Gaming',
      'پوکر': 'Poker',
      'سایر': 'Other',
      'متفرقه': 'Other',
      'جدید': 'New',
      'پیشنهادی': 'Recommended',
      'فارسی': 'Persian',
      'تلویزیون': 'TV',
      'رادیو': 'Radio',
      // Exact playlist group-title values used in this repo
      'سرگرمی انگلیسی و سایر': 'English & Other Entertainment',
      'موزیک انگلیسی و سایر': 'English & Other Music',
      'اخبار انگلیسی و سایر زبان‌ها': 'English & Other News',
      'اخبار انگلیسی و سایر زبان ها': 'English & Other News',
      'فیلم انگلیسی و سایر': 'English & Other Movies',
      'کارتون انگلیسی و سایر': 'English & Other Cartoons',
      'سریال و کمدی': 'Series & Comedy',
      'مستند وعلمی انگلیسی-سایر زبان ها': 'English & Other Documentary/Science',
      'مستند وعلمی انگلیسی-سایر زبان‌ها': 'English & Other Documentary/Science',
      'موزیک راک و کلاسیک': 'Rock & Classic Music',
      'فارسی - تلویزیون': 'Persian - TV',
      'فارسی - استانی و محلی': 'Persian - Provincial & Local',
      'سبک زندگی، آشپزی و سفر': 'Lifestyle, Food & Travel',
      'کلاسیک (فیلم و سریال قدیمی)': 'Classic (Old Movies & Series)',
      'فارسی - فیلم و سریال': 'Persian - Movies & Series',
      'اخبار - فارسی': 'Persian - News',
      'گیمینگ، ورزش‌های الکترونیک و پوکر': 'Gaming, Esports & Poker',
      'گیمینگ، ورزش های الکترونیک و پوکر': 'Gaming, Esports & Poker',
      'فارسی - موزیک': 'Persian - Music',
      'حیوانات و طبیعت': 'Animals & Nature',
      'فیلم اکشن': 'Action Movies',
      'فیلم ترسناک': 'Horror Movies',
    };
    if (map[raw]) return map[raw];
    // normalize minor punctuation/space differences
    const norm = raw.replace(/\s+/g, ' ').replace(/ي/g,'ی').replace(/ك/g,'ک').trim();
    if (map[norm]) return map[norm];
    // composite fallback: replace known tokens (longest first)
    let out = raw;
    const replacements = [
      ['فارسی - فیلم و سریال', 'Persian - Movies & Series'],
      ['فارسی - استانی و محلی', 'Persian - Provincial & Local'],
      ['فارسی - تلویزیون', 'Persian - TV'],
      ['فارسی - موزیک', 'Persian - Music'],
      ['اخبار - فارسی', 'Persian - News'],
      ['شبکه‌های استانی / IRIB', 'Regional / IRIB'],
      ['شبکه های استانی / IRIB', 'Regional / IRIB'],
      ['شبکه‌های استانی/IRIB', 'Regional / IRIB'],
      ['ایران تی‌وی', 'Iran TV'],
      ['ایران تی وی', 'Iran TV'],
      ['ایران زنده', 'Live Iran'],
      ['سرگرمی انگلیسی و سایر', 'English & Other Entertainment'],
      ['موزیک انگلیسی و سایر', 'English & Other Music'],
      ['اخبار انگلیسی و سایر زبان‌ها', 'English & Other News'],
      ['اخبار انگلیسی و سایر زبان ها', 'English & Other News'],
      ['فیلم انگلیسی و سایر', 'English & Other Movies'],
      ['کارتون انگلیسی و سایر', 'English & Other Cartoons'],
      ['سریال و کمدی', 'Series & Comedy'],
      ['موزیک راک و کلاسیک', 'Rock & Classic Music'],
      ['سبک زندگی، آشپزی و سفر', 'Lifestyle, Food & Travel'],
      ['کلاسیک (فیلم و سریال قدیمی)', 'Classic (Old Movies & Series)'],
      ['گیمینگ، ورزش‌های الکترونیک و پوکر', 'Gaming, Esports & Poker'],
      ['گیمینگ، ورزش های الکترونیک و پوکر', 'Gaming, Esports & Poker'],
      ['حیوانات و طبیعت', 'Animals & Nature'],
      ['فیلم اکشن', 'Action Movies'],
      ['فیلم ترسناک', 'Horror Movies'],
      ['مستند وعلمی انگلیسی-سایر زبان ها', 'English & Other Documentary/Science'],
      ['مستند وعلمی انگلیسی-سایر زبان‌ها', 'English & Other Documentary/Science'],
      ['ورزش‌های الکترونیک', 'Esports'],
      ['فیلم و سریال', 'Movies & Series'],
      ['بین‌المللی', 'International'],
      ['بین المللی', 'International'],
      ['ایران', 'Iran'],
      ['ورزشی', 'Sports'],
      ['فیلم', 'Movies'],
      ['سریال', 'Series'],
      ['موزیک', 'Music'],
      ['موسیقی', 'Music'],
      ['اخبار', 'News'],
      ['کودک', 'Kids'],
      ['مذهبی', 'Religious'],
      ['علمی', 'Science'],
      ['ترکی', 'Turkish'],
      ['کردی', 'Kurdish'],
      ['افغان', 'Afghan'],
      ['آذری', 'Azeri'],
      ['منوتو', 'Manoto'],
      ['سرگرمی', 'Entertainment'],
      ['مستند', 'Documentary'],
      ['عمومی', 'General'],
      ['سایر', 'Other'],
    ];
    for (const [fa,en] of replacements) {
      if (out.includes(fa)) out = out.split(fa).join(en);
    }
    if (/[؀-ۿ]/.test(out)) {
      // Last resort: keep original rather than mixing scripts badly.
      return raw;
    }
    return out;
  }

  function renderGroups() {
    const groups = state.groups;
    const allLabel = t('all');
    const radioLabel = state.lang === 'fa' ? '📻 رادیو' : '📻 Radio';
    let html = `<button class="pill${state.activeGroup === '__all__' ? ' active' : ''}" data-group="__all__">${escapeHtml(allLabel)}</button>`;
    html += `<button class="pill${state.activeGroup === '__radio__' ? ' active' : ''}" data-group="__radio__">${escapeHtml(radioLabel)}</button>`;
    for (const g of groups) {
      const active = state.activeGroup === g ? ' active' : '';
      const label = displayGroupName(g);
      html += `<button class="pill${active}" data-group="${escapeHtml(g)}" title="${escapeHtml(g)}">${escapeHtml(label)}</button>`;
    }
    el.groupPills.innerHTML = html;
    el.groupPills.querySelectorAll('[data-group]').forEach(btn => {
      btn.addEventListener('click', () => {
        state.activeGroup = btn.getAttribute('data-group') || '__all__';
        applyFilter();
        renderGroups();
        renderChannelList();
      });
    });
  }

  function qualityClass(q) {
    const v = String(q || '').toUpperCase();
    if (v === '4K' || v === 'UHD') return 'q-4k';
    if (v === 'FHD' || v === '1080P') return 'q-fhd';
    if (v === 'HD' || v === '720P') return 'q-hd';
    if (v === 'SD') return 'q-sd';
    return '';
  }

  function channelInitial(name) {
    const s = String(name || '').trim();
    if (!s) return '?';
    // pick first letter/char (works for Persian too)
    return s[0].toUpperCase();
  }

  function renderSmartHome() {
    const panel = document.getElementById('smartHomePanel');
    if (!panel) return;
    const visible = state.nav === 'home' && state.settings.smartRecommendations !== false && state.smartHomeExpanded && !state.loading && !state.loadingError;
    panel.style.display = visible ? '' : 'none';
    if (el.btnToggleSmartHome) {
      el.btnToggleSmartHome.textContent = t(visible ? 'hideSmartHome' : 'showSmartHome');
      el.btnToggleSmartHome.setAttribute('aria-expanded', visible ? 'true' : 'false');
      el.btnToggleSmartHome.disabled = state.settings.smartRecommendations === false || state.nav !== 'home';
    }
    if (!visible) return;
    const fa = state.lang === 'fa';
    const card = (channel, subtitle, icon = '▶', feedbackKey = '', explanation = '') => channel ? `<div class="smart-home-card-wrap"><button class="smart-home-card" type="button" data-smart-home-key="${escapeHtml(channel.key)}" title="${escapeHtml(channel.name || '')}"><span class="smart-home-icon">${icon}</span><span class="smart-home-copy"><strong>${escapeHtml(channelDisplayName(channel) || channel.name || (fa?'شبکه':'Channel'))}</strong><small>${escapeHtml(subtitle || channel.group || '')}</small>${explanation ? `<small class="smart-home-reason">${escapeHtml(explanation)}</small>` : ''}</span></button>${feedbackKey && state.settings.recommendationFeedbackEnabled !== false ? `<div class="smart-home-feedback"><button type="button" data-rec-vote="up" data-rec-key="${escapeHtml(feedbackKey)}" aria-label="${fa?'مفید بود':'Helpful'}">${fa?'مفید بود':'Helpful'}</button><button type="button" data-rec-vote="down" data-rec-key="${escapeHtml(feedbackKey)}" aria-label="${fa?'مفید نبود':'Not helpful'}">${fa?'مفید نبود':'Not helpful'}</button></div>` : ''}</div>` : '';
    const sections = [];
    const favorites = Object.values(state.favorites || {}).sort((a,b) => (Number(b.savedAt)||0) - (Number(a.savedAt)||0)).slice(0,3);
    if (favorites.length) sections.push(`<div class="smart-home-group"><div class="smart-home-heading">${fa?'علاقه‌مندی‌ها':'Favorites'}</div><div class="smart-home-cards">${favorites.map(item => card(getChannelByKey(item.key), item.group || '', '★')).join('')}</div></div>`);
    const recent = (state.recent || []).slice(0,3);
    if (recent.length) sections.push(`<div class="smart-home-group"><div class="smart-home-heading">${fa?'آخرین کانال‌ها':'Recently played'}</div><div class="smart-home-cards">${recent.map(item => card(getChannelByKey(item.key), item.group || '', '↺')).join('')}</div></div>`);
    if (state.epg && state.epg.loaded) {
      const now = Date.now() - epgOffsetMs();
      const upcoming = [], personalized = [];
      const recentRank = new Map(recent.map((item,index) => [item.key,index]));
      const groupAffinity = new Map();
      [...favorites, ...recent].forEach(item => { const group = normalizeSearchText(item.group || ''); if (group) groupAffinity.set(group, (groupAffinity.get(group)||0) + 1); });
      const hour = String(new Date().getHours());
      for (const channel of (state.channels || []).slice(0, 3000)) {
        const programs = getEpgListForChannel(channel) || [];
        let low = 0, high = programs.length;
        while (low < high) {
          const middle = (low + high) >> 1;
          if (programs[middle].s <= now) low = middle + 1; else high = middle;
        }
        const next = programs[low];
        if (!next || next.s >= now + 24*60*60*1000) continue;
        const item = { channel, program: next };
        if (next.s < now + 6*60*60*1000) upcoming.push(item);
        const favoriteBoost = state.favorites[channel.key] ? 100 : 0;
        const recentBoost = recentRank.has(channel.key) ? Math.max(10, 50 - recentRank.get(channel.key)*8) : 0;
        const groupBoost = Math.min(30, (groupAffinity.get(normalizeSearchText(channel.group || '')) || 0) * 12);
        const habitCount = Number(state.watchHabits && state.watchHabits[channel.key] && state.watchHabits[channel.key][hour]) || 0;
        const hourBoost = Math.min(24, habitCount * 6);
        const feedbackKey = `${channel.key}|program:${normalizeSearchText(next.t)}`;
        const vote = state.recommendationFeedback && state.recommendationFeedback[feedbackKey] && state.recommendationFeedback[feedbackKey].vote;
        const feedbackBoost = vote === 'up' ? 55 : vote === 'down' ? -140 : 0;
        const score = favoriteBoost + recentBoost + groupBoost + hourBoost + feedbackBoost;
        if (score > 0) {
          const explanation = vote === 'up' ? (fa ? 'چون قبلاً این پیشنهاد را مفید دانستید' : 'Because you rated this suggestion helpful')
            : favoriteBoost ? (fa ? 'بر پایهٔ کانال‌های محبوب شما' : 'Based on your favorite channels')
              : recentBoost ? (fa ? 'بر پایهٔ تماشای اخیر شما' : 'Based on your recent viewing')
                : groupBoost ? (fa ? `بر پایهٔ علاقه به گروه ${channel.group}` : `Based on interest in ${channel.group}`)
                  : (fa ? 'بر پایهٔ الگوی تماشای محلی در این ساعت' : 'Based on your local viewing pattern at this hour');
          personalized.push({ ...item, score, feedbackKey, explanation });
        }
      }
      upcoming.sort((a,b) => a.program.s - b.program.s);
      personalized.sort((a,b) => b.score - a.score || a.program.s - b.program.s);
      if (personalized.length) sections.push(`<div class="smart-home-group"><div class="smart-home-heading">${fa?'برنامه‌هایی متناسب با سلیقهٔ شما':'Recommended programmes'}</div><div class="smart-home-cards">${personalized.slice(0,3).map(item => card(item.channel, `${new Date(item.program.s + epgOffsetMs()).toLocaleTimeString(fa?'fa-IR':'en-US',{hour:'2-digit',minute:'2-digit'})} · ${item.program.t}`, '✦', item.feedbackKey, item.explanation)).join('')}</div></div>`);
      if (upcoming.length) sections.push(`<div class="smart-home-group"><div class="smart-home-heading">${fa?'به‌زودی روی آنتن':'Starting soon'}</div><div class="smart-home-cards">${upcoming.slice(0,3).map(item => card(item.channel, `${new Date(item.program.s + epgOffsetMs()).toLocaleTimeString(fa?'fa-IR':'en-US',{hour:'2-digit',minute:'2-digit'})} · ${item.program.t}`, '◷', `${item.channel.key}|program:${normalizeSearchText(item.program.t)}`)).join('')}</div></div>`);
    }
    panel.innerHTML = sections.length ? `<div class="smart-home-title">${fa?'پیشنهادهای خانه':'For you'}</div>${sections.join('')}` : '';
    panel.querySelectorAll('[data-smart-home-key]').forEach(button => button.addEventListener('click', () => {
      const key = button.getAttribute('data-smart-home-key');
      if (key) playChannelByKey(key);
    }));
    panel.querySelectorAll('[data-rec-vote]').forEach(button => button.addEventListener('click', event => {
      event.stopPropagation();
      const key = button.getAttribute('data-rec-key');
      if (!key) return;
      state.recommendationFeedback[key] = { vote: button.getAttribute('data-rec-vote'), at: Date.now() };
      const keys = Object.keys(state.recommendationFeedback);
      if (keys.length > 300) delete state.recommendationFeedback[keys[0]];
      persist();
      renderSmartHome();
    }));
  }

  function renderChannelList() {
    renderSmartHome();
    if (el.channelList._onScrollMore) {
      el.channelList.removeEventListener('scroll', el.channelList._onScrollMore);
      el.channelList._onScrollMore = null;
    }
    const items = state.filteredChannels;
    el.channelCount.textContent = `${items.length.toLocaleString(state.lang === 'fa' ? 'fa-IR' : 'en-US')} ${t('channelWord')}`;

    if (state.loading) {
      el.channelList.style.display = 'none';
      el.emptyState.style.display = 'none';
      el.loadingState.style.display = 'block';
      el.loadingTitle.textContent = t('loadingPlaylist');
      el.loadingSub.textContent = t('loadingPlaylistSub');
      return;
    }

    if (state.loadingError) {
      el.channelList.style.display = 'none';
      el.loadingState.style.display = 'none';
      el.emptyState.style.display = 'block';
      el.emptyTitle.textContent = t('loadingFailed');
      el.emptySub.textContent = state.loadingError + ' — ' + t('loadingFailedSub');
      return;
    }

    if (!items.length) {
      el.channelList.style.display = 'none';
      el.loadingState.style.display = 'none';
      el.emptyState.style.display = 'block';
      if (state.nav === 'favorites') {
        el.emptyTitle.textContent = t('favorites');
        el.emptySub.textContent = t('favoritesEmpty');
      } else if (state.nav === 'recent') {
        el.emptyTitle.textContent = t('recent');
        el.emptySub.textContent = t('recentEmpty');
      } else {
        el.emptyTitle.textContent = t('noChannelFound');
        el.emptySub.textContent = t('noChannelFoundSub');
      }
      return;
    }

    el.emptyState.style.display = 'none';
    el.loadingState.style.display = 'none';
    el.channelList.style.display = 'block';

    const total = items.length;
    const virtualize = state.settings.viewMode !== 'grid';
    // A different list (search, group, sort, …) starts at the top; a redraw of the same one stays put.
    const viewKey = JSON.stringify([state.nav, state.activePackId, state.activeGroup, state.search, state.countryFilter,
      state.qualityFilter, state.favoritesOnly, state.sortBy, state.settings.viewMode]);
    const sameView = el.channelList._viewKey === viewKey;
    el.channelList._viewKey = viewKey;
    if (!sameView) el.channelList.scrollTop = 0;
    el.channelList.classList.toggle('virtualized-list', virtualize);
    if (!virtualize) {
      const CHUNK = 100;
      let rendered = Math.min(total, sameView ? Math.max(CHUNK, el.channelList._gridRendered || 0) : CHUNK);
      el.channelList._gridRendered = rendered;
      el.channelList.innerHTML = buildChannelItemsHtml(items, 0, rendered);
      bindChannelItemEvents(el.channelList);
      if (total > rendered) {
        const onScroll = () => {
          if (rendered >= total || el.channelList.scrollTop + el.channelList.clientHeight < el.channelList.scrollHeight - 600) return;
          const next = Math.min(total, rendered + CHUNK);
          const frag = document.createElement('div'); frag.innerHTML = buildChannelItemsHtml(items, rendered, next);
          while (frag.firstChild) el.channelList.appendChild(frag.firstChild);
          bindChannelItemEvents(el.channelList, rendered); rendered = next; el.channelList._gridRendered = rendered;
        };
        el.channelList._onScrollMore = onScroll;
        el.channelList.addEventListener('scroll', onScroll);
        setTimeout(onScroll, 50);
      }
      return;
    }
    // Windowed rendering keeps only viewport rows plus a small overscan in the DOM.
    // Fixed row height plus its 4px margin (feature-polish.css).
    const rowHeight = state.settings.viewMode === 'compact' ? 58 : 92;
    const overscan = 8;
    let lastFirst = -1, lastLast = -1;
    const updateWindow = () => {
      const viewport = Math.max(200, el.channelList.clientHeight || 600);
      const count = Math.ceil(viewport / rowHeight) + overscan * 2;
      // The list may have become shorter than the old scroll position; never start past its end.
      const first = Math.max(0, Math.min(Math.floor(el.channelList.scrollTop / rowHeight) - overscan, total - count));
      const last = Math.min(total, first + count);
      if (first === lastFirst && last === lastLast) return;
      lastFirst = first; lastLast = last;
      const top = document.createElement('div'); top.className = 'virtual-spacer'; top.style.height = `${first * rowHeight}px`;
      const bottom = document.createElement('div'); bottom.className = 'virtual-spacer'; bottom.style.height = `${Math.max(0, (total - last) * rowHeight)}px`;
      el.channelList.replaceChildren(top);
      const fragment = document.createElement('div'); fragment.innerHTML = buildChannelItemsHtml(items, first, last);
      while (fragment.firstChild) el.channelList.appendChild(fragment.firstChild);
      el.channelList.appendChild(bottom);
      bindChannelItemEvents(el.channelList, 0, true);
    };
    el.channelList._onScrollMore = updateWindow;
    updateWindow();
    el.channelList.addEventListener('scroll', updateWindow, { passive: true });
  }

  function buildChannelItemsHtml(items, start, end) {
    let out = '';
    for (let i = start; i < end; i++) {
      const ch = items[i];
      out += buildChannelItemHtml(ch, i);
    }
    return out;
  }

  function buildChannelItemHtml(ch, index) {
    const active = ch.key === state.selectedChannelKey ? ' active' : '';
    const playing = ch.key === state.playing.channelKey ? ' playing' : '';
    const isFav = !!state.favorites[ch.key];
    const isPinned = !!(state.pinnedChannels && state.pinnedChannels[ch.key]);
    const locked = isChannelLocked(ch);
    const geo = isGeoBlocked(ch);
    const hasBackup = Array.isArray(ch.sources) && ch.sources.length > 1;
    const name = channelDisplayName(ch);
    const logo = ch.logoUrl ? `<img src="${escapeHtml(ch.logoUrl)}" alt="" loading="lazy" decoding="async" referrerpolicy="no-referrer" onerror="this.style.display='none';this.nextElementSibling.style.display='flex';" /><span class="channel-logo-fallback" style="display:none;">${escapeHtml(channelInitial(name))}</span>`
      : `<span class="channel-logo-fallback">${escapeHtml(channelInitial(name))}</span>`;
    const q = ch.quality ? `<span class="channel-quality ${qualityClass(ch.quality)}">${escapeHtml(ch.quality)}</span>` : '';
    const num = Number.isFinite(ch.number) ? String(ch.number) : (Number.isFinite(ch.sortOrder) ? String(ch.sortOrder + 1) : String(index + 1));
    const showNum = state.settings.showChannelNumbers !== false;
    const groupLabel = displayGroupName(ch.group || '');
    const metaGroup = escapeHtml(groupLabel);
    const favClass = isFav ? 'fav-on' : 'fav-off';
    const favIcon = isFav ? '★' : '☆';
    const badges = [
      hasBackup ? `<span class="badge-pin" title="Backup">${escapeHtml(state.lang==='fa'?'بکاپ':'Backup')}</span>` : '',
      isPinned ? `<span class="badge-pin" title="Pinned">📌</span>` : '',
      locked ? `<span class="badge-lock" title="Locked">🔒</span>` : '',
      geo ? `<span class="badge-geo" title="${escapeHtml(state.lang==='fa'?'محدودیت جغرافیایی':'Geo-blocked')}">${escapeHtml(state.lang==='fa'?'جغرافیایی':'GEO')}</span>` : '',
      isNot24x7(ch) ? `<span class="badge-geo" title="${escapeHtml(state.lang==='fa'?'پخش ۲۴ ساعته ندارد':'Not 24/7')}">${escapeHtml(state.lang==='fa'?'۲۴/۷ نیست':'NOT 24/7')}</span>` : '',
      isDrmFlagged(ch) ? `<span class="badge-geo" title="${escapeHtml(state.lang==='fa'?'نیازمند DRM/اشتراک':'DRM protected')}">DRM</span>` : '',
      ch.isNew === true ? `<span class="badge-new" title="${escapeHtml(state.lang==='fa'?'تازه‌وارد و آزمون سلامت را گذرانده':'Recently admitted after a health probation')}">${escapeHtml(state.lang==='fa'?'جدید':'NEW')}</span>` : '',
    ].filter(Boolean).join(' ');

    return `
      <div class="channel-item${active}${playing}" data-ch-key="${escapeHtml(ch.key)}" data-index="${index}">
        <div class="channel-num">${showNum ? escapeHtml(num) : ''}</div>
        <div class="channel-logo">${logo}</div>
        <div class="channel-body">
          <div class="channel-name" title="${escapeHtml(name)}">${showNum ? `<span class="channel-number-badge">${escapeHtml(num)}</span>` : ''}${escapeHtml(name)}</div>
          <div class="channel-meta">
            <span class="channel-group" title="${escapeHtml(ch.group || '')}">${metaGroup}</span>
            ${q}
            ${badges}
          </div>
        </div>
        <div class="channel-actions">
          <button class="icon-btn ${favClass}" data-fav-key="${escapeHtml(ch.key)}" title="Favorite">${favIcon}</button>
          <button class="icon-btn" data-more-key="${escapeHtml(ch.key)}" title="More">⋯</button>
        </div>
      </div>`;
  }

  // Electron does not implement the native text prompt, so text entry and action menus
  // use one in-app dialog. Resolves to the entered text, the chosen action id,
  // or null when dismissed.
  let appDialogResolve = null;

  function isAppDialogOpen() {
    return !!(el.appDialog && el.appDialog.classList.contains('show'));
  }

  function closeAppDialog(result = null) {
    if (el.appDialog) {
      el.appDialog.classList.remove('show');
      el.appDialog.setAttribute('aria-hidden', 'true');
    }
    const resolve = appDialogResolve;
    appDialogResolve = null;
    if (resolve) resolve(result);
  }

  function openAppDialog({ title, sub = '', value = null, inputMode = 'text', actions = null }) {
    closeAppDialog(null);
    if (!el.appDialog) return Promise.resolve(null);
    const menu = Array.isArray(actions);
    el.appDialogTitle.textContent = title;
    el.appDialogSub.textContent = sub;
    el.appDialogSub.hidden = !sub;
    el.appDialogField.hidden = menu;
    el.appDialogOk.hidden = menu;
    el.appDialogOk.textContent = t('ok');
    el.appDialogCancel.textContent = t('cancel');
    el.appDialogActions.hidden = !menu;
    el.appDialogActions.replaceChildren();
    for (const action of (menu ? actions : [])) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'btn-secondary';
      button.textContent = action.label;
      button.addEventListener('click', () => closeAppDialog(action.id));
      el.appDialogActions.appendChild(button);
    }
    el.appDialogInput.value = value === null ? '' : String(value);
    el.appDialogInput.inputMode = inputMode;
    el.appDialog.classList.add('show');
    el.appDialog.setAttribute('aria-hidden', 'false');
    setTimeout(() => {
      if (!isAppDialogOpen()) return;
      if (menu) { const first = el.appDialogActions.querySelector('button'); if (first) first.focus(); }
      else { el.appDialogInput.focus(); el.appDialogInput.select(); }
    }, 0);
    return new Promise(resolve => { appDialogResolve = resolve; });
  }

  function promptText(title, value = '', inputMode = 'text') {
    return openAppDialog({ title, value, inputMode });
  }

  function bindAppDialog() {
    if (!el.appDialog) return;
    el.appDialogBackdrop.addEventListener('click', () => closeAppDialog(null));
    el.appDialogCancel.addEventListener('click', () => closeAppDialog(null));
    el.appDialogOk.addEventListener('click', () => closeAppDialog(el.appDialogInput.value));
    el.appDialogInput.addEventListener('keydown', event => {
      if (event.key === 'Enter') { event.preventDefault(); closeAppDialog(el.appDialogInput.value); }
    });
  }

  async function promptChannelActions(ch) {
    if (!ch) return;
    const fa = state.lang === 'fa';
    const has = map => !!(map && map[ch.key]);
    const action = await openAppDialog({
      title: channelDisplayName(ch),
      sub: fa ? 'یک عملیات را انتخاب کنید' : 'Choose an action',
      actions: [
        { id: 'rename', label: fa ? 'تغییر نام' : 'Rename' },
        { id: 'pin', label: has(state.pinnedChannels) ? (fa ? 'برداشتن پین' : 'Unpin') : (fa ? 'پین' : 'Pin') },
        { id: 'hide', label: has(state.hiddenChannels) ? (fa ? 'نمایش' : 'Unhide') : (fa ? 'پنهان کردن' : 'Hide') },
        { id: 'lock', label: has(state.lockedChannels) ? (fa ? 'باز کردن قفل کانال' : 'Unlock channel') : (fa ? 'قفل کردن کانال' : 'Lock channel') },
        { id: 'copy', label: fa ? 'کپی لینک' : 'Copy URL' },
        { id: 'remind', label: fa ? 'افزودن یادآور (EPG بعدی)' : 'Add reminder (next EPG)' },
      ],
    });
    const toggle = map => { if (map[ch.key]) delete map[ch.key]; else map[ch.key] = true; };
    if (action === 'rename') {
      const next = await promptText(fa ? 'نام جدید:' : 'New name:', channelDisplayName(ch));
      if (next === null) return;
      const v = next.trim();
      if (!v || v === ch.name) delete state.channelRenames[ch.key]; else state.channelRenames[ch.key] = v;
      persist(); renderChannelList();
      const playing = getChannelByKey(state.playing.channelKey);
      if (playing) updateNowPlayingUI(playing, (playing.sources || [])[state.playing.sourceIndex], state.playing.sourceIndex);
    } else if (action === 'pin') {
      toggle(state.pinnedChannels);
      persist(); applyFilter(); renderChannelList();
    } else if (action === 'hide') {
      toggle(state.hiddenChannels);
      persist(); applyFilter(); renderChannelList();
    } else if (action === 'lock') {
      if (isParentalControlLocked()) { showParentalPinRequired(); return; }
      toggle(state.lockedChannels);
      persist(); applyFilter(); renderChannelList(); renderParentalStatus();
      if (state.lockedChannels[ch.key] && !state.settings.parentalEnabled) {
        showToast(fa ? 'برای اثر کردن قفل، در تنظیمات یک PIN ثبت کنید.' : 'Set a PIN in Settings for the lock to take effect.', 'warn');
      }
    } else if (action === 'copy') {
      const url = ch.sources && ch.sources[0] && ch.sources[0].url;
      if (url) navigator.clipboard?.writeText(url).then(()=>showToast(t('linkCopied'), 'good')).catch(()=>{});
    } else if (action === 'remind') {
      addReminderForChannel(ch);
    }
  }

  function overlappingReminders(startMs, stopMs) {
    return (state.reminders || []).filter(r => Number(r.startMs) < stopMs && Number(r.stopMs) > startMs);
  }

  function addReminderForChannel(ch) {
    const nn = getNowNextForChannel(ch);
    const target = nn && (nn.next || nn.now);
    if (!target) { showToast(state.lang==='fa'?'EPG برای این کانال موجود نیست':'No EPG available for this channel', 'error'); return; }
    // Same id as the guide: based on the unshifted EPG start time.
    const id = ch.key + '|' + (target.s - epgOffsetMs());
    if ((state.reminders||[]).some(r => r.id === id)) { showToast(state.lang==='fa'?'یادآور قبلاً ثبت شده':'Reminder already exists', 'warn'); return; }
    const overlaps = overlappingReminders(target.s, target.e);
    state.reminders.push({ id, channelKey: ch.key, channelName: channelDisplayName(ch), title: target.t, startMs: target.s, stopMs: target.e, packId: state.activePackId });
    persist(); renderRemindersList();
    showToast(overlaps.length ? (state.lang==='fa' ? `یادآور ثبت شد؛ هم‌زمان با ${overlaps.slice(0,2).map(r=>r.title || r.channelName || 'برنامه').join('، ')} است.` : `Reminder saved; overlaps ${overlaps.slice(0,2).map(r=>r.title || r.channelName || 'programme').join(', ')}.`) : (state.lang==='fa'?'یادآور ثبت شد':'Reminder saved'), overlaps.length ? 'warn' : 'good');
  }

  function bindChannelItemEvents(container, fromIndex = 0) {
    // Bind only items that don't have handlers
    container.querySelectorAll('.channel-item').forEach(item => {
      if (item._bound) return;
      item._bound = true;
      item.addEventListener('click', (e) => {
        const moreBtn = e.target.closest('[data-more-key]');
        if (moreBtn) {
          e.preventDefault();
          e.stopPropagation();
          const key = moreBtn.getAttribute('data-more-key');
          const ch = getChannelByKey(key);
          promptChannelActions(ch);
          return;
        }
        const favBtn = e.target.closest('[data-fav-key]');
        if (favBtn) {
          e.preventDefault();
          e.stopPropagation();
          const key = favBtn.getAttribute('data-fav-key');
          toggleFavoriteByKey(key);
          return;
        }
        const key = item.getAttribute('data-ch-key');
        if (key) playChannelByKey(key);
      });
      item.addEventListener('contextmenu', (e) => {
        e.preventDefault();
        const key = item.getAttribute('data-ch-key');
        const ch = getChannelByKey(key);
        promptChannelActions(ch);
      });
    });
  }

  function computeGroups(channels) {
    const seen = new Set();
    const groups = [];
    for (const ch of channels) {
      const g = String(ch.group || '').trim() || 'Other';
      if (seen.has(g)) continue;
      seen.add(g);
      groups.push(g);
    }
    return groups;
  }

  let channelLookupSource = null;
  let channelLookup = new Map();

  function xtreamMetadataForSavedChannel(channel) {
    if (!channel || channel.isXtream !== true) return {};
    const streamId = String(channel.xtreamStreamId || '').replace(/[^0-9]/g, '');
    if (!streamId || Number(streamId) <= 0) return {};
    const duration = Number(channel.xtreamArchiveDuration);
    return {
      isXtream: true,
      xtreamStreamId: streamId,
      xtreamArchive: channel.xtreamArchive === true,
      xtreamArchiveDuration: Number.isFinite(duration) ? Math.max(0, Math.min(24 * 365, Math.round(duration))) : 0,
    };
  }

  function applyXtreamMetadata(target, channel) {
    const metadata = xtreamMetadataForSavedChannel(channel);
    let changed = false;
    for (const field of ['isXtream', 'xtreamStreamId', 'xtreamArchive', 'xtreamArchiveDuration']) {
      const next = metadata[field];
      if (next === undefined) {
        if (Object.prototype.hasOwnProperty.call(target, field)) { delete target[field]; changed = true; }
      } else if (target[field] !== next) {
        target[field] = next;
        changed = true;
      }
    }
    return changed;
  }

  function getChannelByKey(key) {
    if (!key) return null;
    // Rebuild only when the catalog array is replaced. A cached index avoids
    // repeated linear scans while rendering settings and channel actions.
    if (channelLookupSource !== state.channels) {
      channelLookupSource = state.channels;
      channelLookup = new Map((state.channels || []).map(channel => [channel.key, channel]));
    }
    const found = channelLookup.get(key);
    if (found) return found;
    // Search in favorites (stored snapshot)
    const fav = state.favorites[key];
    if (fav && fav.sources && fav.sources.length) {
      return {
        key: fav.key,
        packId: fav.packId || '',
        name: fav.name || 'Channel',
        group: fav.group || '',
        tvgId: fav.tvgId || '',
        tvgName: fav.tvgName || '',
        originalTvgId: fav.originalTvgId || '',
        country: fav.country || '',
        language: fav.language || '',
        number: Number.isFinite(fav.number) ? fav.number : null,
        logoUrl: fav.logoUrl || '',
        quality: fav.quality || '',
        sources: fav.sources,
        ...xtreamMetadataForSavedChannel(fav),
      };
    }
    // Search in recent
    const rec = state.recent.find(r => r.key === key);
    if (rec && rec.sources && rec.sources.length) {
      return {
        key: rec.key,
        packId: rec.packId || '',
        name: rec.name || 'Channel',
        group: rec.group || '',
        tvgId: rec.tvgId || '',
        tvgName: rec.tvgName || '',
        originalTvgId: rec.originalTvgId || '',
        country: rec.country || '',
        language: rec.language || '',
        number: Number.isFinite(rec.number) ? rec.number : null,
        logoUrl: rec.logoUrl || '',
        quality: rec.quality || '',
        sources: rec.sources,
        ...xtreamMetadataForSavedChannel(rec),
      };
    }
    // Xtream on-demand items (movies/series episodes) live outside the channel catalog.
    const vodChannel = getXtreamVodChannelByKey(key);
    if (vodChannel) return vodChannel;
    return null;
  }

  function findCurrentFilteredIndex() {
    const key = state.selectedChannelKey || state.playing.channelKey;
    if (!key) return -1;
    return state.filteredChannels.findIndex(c => c.key === key);
  }

  // ---------------------------------------------------------------------------
  // Playback
  // ---------------------------------------------------------------------------
  let hlsInstance = null;
  let playbackRequestId = 0;
  let playbackSourceGeneration = 0;
  let playbackAttemptCounter = 0; // session-only diagnostic id; not a security value
  let keyboardShortcutRecordingAction = '';
  let subtitleUserSelection = false;
  const subtitleCueDelayController = window.SubtitleTrackPolicy.createCueDelayController();
  const observedNativeSubtitleTracks = new WeakSet();
  const nativeAudioTrackDefaults = new WeakMap();
  let externalSubtitleElement = null;
  let externalSubtitleObjectUrl = '';
  let externalSubtitleChannelKey = '';
  let libVlcStartupWatchdog = null;
  let libVlcFallbackSources = new Set();
  // One HLS.js -> native HTMLVideoElement fallback per mirror for each channel request.
  // These are actual playback retries following a user-initiated play, never background probes.
  let nativeFallbackSources = new Set();

  let startupWatchdog = null;
  let startupWatchdogToken = 0;
  function clearStartupWatchdog() {
    startupWatchdogToken++;
    if (startupWatchdog) { clearTimeout(startupWatchdog); startupWatchdog = null; }
  }
  function armStartupWatchdog(channel, sourceIndex, ms) {
    clearStartupWatchdog();
    const token = startupWatchdogToken;
    const requestId = playbackRequestId;
    const sourceGeneration = playbackSourceGeneration;
    const engine = state.playing.activeEngine;
    startupWatchdog = setTimeout(() => {
      if (token !== startupWatchdogToken) return;
      if (requestId !== playbackRequestId || sourceGeneration !== playbackSourceGeneration ||
          state.playing.activeEngine !== engine) return;
      startupWatchdog = null;
      const cur = getChannelByKey(state.playing.channelKey);
      if (!cur || cur.key !== (channel && channel.key)) return;
      if (state.playing.sourceIndex !== sourceIndex) return;
      // If already playing, don't failover
      if (!el.video.paused && el.video.currentTime > 0.2) return;
      logEvent('warn', `Startup timeout (${ms}ms) on mirror ${sourceIndex + 1}/${(cur.sources||[]).length} for ${cur.name || ''}`);
      if (hlsInstance ? tryAlternativePlaybackFallback(cur, sourceIndex, 'startup-timeout')
        : tryLibVlcPlaybackFallback(cur, sourceIndex, 'startup-timeout')) return;
      try { if (hlsInstance) { hlsInstance.destroy(); hlsInstance = null; } } catch(_){}
      failoverToNextMirror(cur, 'timeout');
    }, ms);
  }

  function destroyHls() {
    clearStartupWatchdog();
    if (hlsInstance) {
      try { hlsInstance.destroy(); } catch (_) { /* noop */ }
      hlsInstance = null;
    }
  }

  function isHlsUrl(url) {
    const u = String(url || '').toLowerCase();
    return u.includes('.m3u8') || u.includes('.m3u') || u.includes('format=m3u8') || u.includes('output=m3u8');
  }

  function clearLibVlcStartupWatchdog() {
    if (libVlcStartupWatchdog) { clearTimeout(libVlcStartupWatchdog); libVlcStartupWatchdog = null; }
  }

  let libVlcSurfaceTimer = null;
  let libVlcSurfaceShown = false;
  let libVlcSurfaceBounds = '';

  // The libVLC picture is a native window above the page, so CSS cannot put Settings, a dialog
  // or a menu over it. Show it only where the page itself would show the player.
  function isPlayerAreaUncovered(host) {
    const box = host.getBoundingClientRect();
    if (box.width < 2 || box.height < 2) return false;
    return [[0.5, 0.5], [0.15, 0.15], [0.85, 0.15], [0.15, 0.85], [0.85, 0.85]].every(([x, y]) => {
      const top = document.elementFromPoint(box.left + box.width * x, box.top + box.height * y);
      return !!top && host.contains(top);
    });
  }

  function syncLibVlcSurface(attemptId) {
    const api = window.desktopAPI;
    const host = document.getElementById('playerVideoWrap');
    if (!api || !api.setLibVlcSurfaceVisible || !host) return;
    const currentAttemptId = attemptId === undefined
      ? (typeof activeLibVlcAttemptId === 'undefined' ? '' : activeLibVlcAttemptId)
      : attemptId;
    const visible = host.classList.contains('libvlc-active') && isPlayerAreaUncovered(host);
    const box = host.getBoundingClientRect();
    const bounds = [box.left, box.top, box.width, box.height].map(Math.round).join(',');
    if (visible !== libVlcSurfaceShown) api.setLibVlcSurfaceVisible(visible, currentAttemptId).catch(() => {});
    else if (visible && bounds !== libVlcSurfaceBounds) api.notifyLibVlcLayoutChange(currentAttemptId).catch(() => {});
    libVlcSurfaceShown = visible;
    libVlcSurfaceBounds = bounds;
  }

  function setLibVlcSurfaceActive(active, attemptId) {
    const host = document.getElementById('playerVideoWrap');
    if (host) host.classList.toggle('libvlc-active', !!active);
    if (active && !libVlcSurfaceTimer) libVlcSurfaceTimer = setInterval(syncLibVlcSurface, 120);
    if (!active && libVlcSurfaceTimer) { clearInterval(libVlcSurfaceTimer); libVlcSurfaceTimer = null; }
    syncLibVlcSurface(attemptId);
  }

  function handleLibVlcPlaybackEvent(payload = {}) {
    const eventName = String(payload.event || '');
    const eventAttemptId = payload.attemptId == null ? '' : String(payload.attemptId);
    const activeAttemptId = String(activeLibVlcAttemptId || '');
    // An untagged event is not proof that the current attempt is still alive. In
    // particular, ignore it after stop/channel changes have cleared the attempt.
    if (!activeAttemptId || eventAttemptId !== activeAttemptId) return;
    if (state.playing.activeEngine !== 'libvlc') return;
    if (eventName === 'playing') {
      libVlcIsPlaying = true;
      setPlayStatsFreshness('current');
      recordPlaybackResumed();
      el.btnPlayPause.textContent = '⏸';
      notifyPlaybackActive(true);
      return;
    }
    // The start-up watchdog keeps running until the stream really moves: libVLC also reports
    // "playing" for a stream that opened and then sent nothing, which left a black player.
    if (eventName === 'progress') {
      if (state.playing.activeEngine !== 'libvlc') return;
      clearLibVlcStartupWatchdog();
      finishPlaybackAttempt('playing');
      applyVodResumeIfPending();
      return;
    }
    if (eventName === 'paused') clearLibVlcStartupWatchdog();
    if (['paused', 'stopped', 'error', 'endReached'].includes(eventName)) libVlcIsPlaying = false;
    if (eventName === 'buffering' && state.playing.activeEngine === 'libvlc') {
      recordPlaybackWaiting();
      return;
    }
    if (state.playing.activeEngine === 'libvlc') {
      if (eventName === 'paused' || eventName === 'stopped') {
        recordPlaybackPaused();
        recordVodProgress('pause').catch(() => {});
        setPlayStatsFreshness('paused');
        el.btnPlayPause.textContent = '▶';
        notifyPlaybackActive(false);
      }
      if (eventName === 'error' || eventName === 'endReached') {
        recordPlaybackPaused(eventName === 'endReached');
        recordVodProgress(eventName === 'endReached' ? 'ended' : 'pause').catch(() => {});
        clearLibVlcStartupWatchdog();
        const channel = getChannelByKey(state.playing.channelKey);
        if (eventName === 'endReached' && channel && state.playing.startedAt && isFinishedRecording(channel)) {
          stopEmbeddedLibVlc();
          setActivePlaybackEngine('stopped');
          setPlayStatsFreshness('ended');
          el.btnPlayPause.textContent = '▶';
          notifyPlaybackActive(false);
          return;
        }
        // After a drop, reconnect with the engine that worked; another engine is only for streams that never played.
        if (eventName === 'error' && channel && !wasPlayingWell() && tryNativePlaybackFallback(channel, state.playing.sourceIndex, 'unsupported')) return;
        if (channel) failoverToNextMirror(channel, eventName === 'error' ? 'libvlc-error' : 'ended');
        else { stopEmbeddedLibVlc(); setActivePlaybackEngine('libvlc-failed'); }
      }
    }
  }

  function updateEmbeddedEngineStatus(status = {}) {
    const statusAttemptId = status.attemptId == null ? '' : String(status.attemptId);
    const activeAttemptId = String(activeLibVlcAttemptId || '');
    const hasStatusRevision = Number.isSafeInteger(status.revision) && status.revision >= 0;
    if (hasStatusRevision && status.revision < libVlcStatusRevision) return;
    // Revisions are process-wide and monotonic, so a late response from an old
    // attempt also cannot make an older status acceptable again.
    if (hasStatusRevision) libVlcStatusRevision = status.revision;
    if (statusAttemptId && statusAttemptId !== activeAttemptId) return;
    libVlcAvailable = !!status.available;
    // Status refreshes can be delayed behind an event or a new attempt. Only a
    // status for the live attempt may change its playing flag; an untagged
    // metadata refresh must never resurrect a stopped/previous stream.
    if (typeof status.playing === 'boolean') {
      if (activeAttemptId && statusAttemptId === activeAttemptId) {
        libVlcIsPlaying = status.playing && state.playing.activeEngine === 'libvlc';
      } else if (!activeAttemptId) {
        libVlcIsPlaying = false;
      }
    }
    libVlcRuntimeBundled = !!status.bundled;
    libVlcStatusReason = String(status.reason || '');
    const node = document.getElementById('libVlcRuntimeStatus');
    if (!node) return;
    const fa = state.lang === 'fa';
    if (libVlcAvailable) {
      node.textContent = libVlcRuntimeBundled
        ? (fa ? 'موتور libVLC توکار آماده است.' : 'Embedded libVLC engine is ready.')
        : (fa ? 'libVLC برای اجرای توسعه پیدا شد؛ در بستهٔ نهایی باید runtime توزیع‌شده همراه برنامه باشد.' : 'A development libVLC runtime was found; packaged builds need the redistributable runtime bundled.');
      node.classList.toggle('good', libVlcRuntimeBundled);
      node.classList.toggle('warn', !libVlcRuntimeBundled);
    } else {
      node.textContent = libVlcStatusReason === 'initialization-failed'
        ? (fa ? 'راه‌اندازی libVLC ممکن نشد؛ موتور فعلی همچنان فعال است.' : 'libVLC could not initialize; the current player remains available.')
        : (fa ? 'runtime libVLC در بسته موجود نیست؛ موتور فعلی بدون تغییر کار می‌کند.' : 'The libVLC runtime is not bundled; the current player remains unchanged.');
      node.classList.remove('good');
      node.classList.add('warn');
    }
  }

  function connectEmbeddedEngineEvents() {
    const api = window.desktopAPI;
    if (!api) return;
    if (api.onLibVlcPlaybackEvent) api.onLibVlcPlaybackEvent(handleLibVlcPlaybackEvent);
    if (api.onLibVlcStatus) api.onLibVlcStatus(updateEmbeddedEngineStatus);
    if (api.getLibVlcStatus) api.getLibVlcStatus()
      .then(updateEmbeddedEngineStatus)
      .catch(() => updateEmbeddedEngineStatus({ available: false, reason: 'status-unavailable' }));
  }

  function stopEmbeddedLibVlc() {
    clearLibVlcStartupWatchdog();
    playbackSourceGeneration++;
    const attemptId = activeLibVlcAttemptId || lastLibVlcAttemptId;
    lastLibVlcAttemptId = attemptId;
    activeLibVlcAttemptId = '';
    let stopped = Promise.resolve({ ok: false });
    if (window.desktopAPI && window.desktopAPI.controlLibVlc) {
      stopped = window.desktopAPI.controlLibVlc({ action: 'stop', attemptId }).catch(() => ({ ok: false }));
    }
    libVlcIsPlaying = false;
    setLibVlcSurfaceActive(false, attemptId);
    return stopped;
  }

  function armLibVlcStartupWatchdog(channel, sourceIndex, requestId, ms = 16000, attemptId = '') {
    clearLibVlcStartupWatchdog();
    libVlcStartupWatchdog = setTimeout(() => {
      // A same-source retry has the same request/channel/source but a new native
      // attempt id. Do not let its predecessor clear or fire the new watchdog.
      if (attemptId && attemptId !== activeLibVlcAttemptId) return;
      libVlcStartupWatchdog = null;
      if (requestId !== playbackRequestId || state.playing.activeEngine !== 'libvlc' ||
          state.playing.channelKey !== channel.key || state.playing.sourceIndex !== sourceIndex) return;
      logEvent('warn', `libVLC startup timeout on mirror ${sourceIndex + 1}`);
      if (tryNativePlaybackFallback(channel, sourceIndex, 'startup-timeout')) return;
      stopEmbeddedLibVlc();
      setActivePlaybackEngine('libvlc-failed');
      failoverToNextMirror(channel, 'libvlc-timeout');
    }, ms);
  }

  function isCurrentLibVlcAttempt(channel, sourceIndex, requestId, attemptId) {
    return !!channel && requestId === playbackRequestId && attemptId === activeLibVlcAttemptId &&
      state.playing.activeEngine === 'libvlc' &&
      state.playing.channelKey === channel.key &&
      state.playing.sourceIndex === sourceIndex;
  }

  function startEmbeddedLibVlc(channel, sourceIndex, url, requestId) {
    if (!libVlcAvailable || !window.desktopAPI || !window.desktopAPI.playLibVlc) return false;
    const source = (channel.sources || [])[sourceIndex];
    if (!source || !url) return false;
    // A same-channel/source retry is still a new native stream. Invalidate the
    // previous attempt before issuing another play IPC, even when its request
    // id and mirror index are unchanged.
    if (activeLibVlcAttemptId) stopEmbeddedLibVlc();
    const attemptId = `vlc-${Date.now().toString(36)}-${(++libVlcAttemptCounter).toString(36)}-${Math.random().toString(36).slice(2, 10) || '0'}`;
    activeLibVlcAttemptId = attemptId;
    lastLibVlcAttemptId = attemptId;
    libVlcIsPlaying = false;
    libVlcMuted = !!el.video.muted;
    setActivePlaybackEngine('libvlc');
    armLibVlcStartupWatchdog(channel, sourceIndex, requestId, 16000, attemptId);
    const headers = getEffectiveStreamHeaders(source);
    // Register the attempt in the main process before showing its native
    // surface. Otherwise the surface guard can reject the first visibility
    // command while libVLC is still initializing, leaving a black window.
    const playRequest = window.desktopAPI.playLibVlc({ url, attemptId, userAgent: headers.userAgent, referer: headers.referer });
    setLibVlcSurfaceActive(true, attemptId);
    playRequest
      .then(result => {
        if (!isCurrentLibVlcAttempt(channel, sourceIndex, requestId, attemptId)) return;
        if (!result || !result.ok || (result.attemptId && result.attemptId !== attemptId)) {
          clearLibVlcStartupWatchdog();
          if (!tryNativePlaybackFallback(channel, sourceIndex, 'unsupported')) failoverToNextMirror(channel, 'libvlc-unavailable');
          return;
        }
        window.desktopAPI.controlLibVlc({ action: 'set-volume', value: Number(el.volumeRange.value) || 0, attemptId }).catch(() => {});
        window.desktopAPI.controlLibVlc({ action: 'set-mute', value: libVlcMuted, attemptId }).catch(() => {});
      })
      .catch(error => {
        if (!isCurrentLibVlcAttempt(channel, sourceIndex, requestId, attemptId)) return;
        console.warn('Embedded libVLC start failed:', error);
        clearLibVlcStartupWatchdog();
        if (!tryNativePlaybackFallback(channel, sourceIndex, 'unsupported')) failoverToNextMirror(channel, 'libvlc-unavailable');
      });
    return true;
  }

  function tryLibVlcPlaybackFallback(channel, sourceIndex, reason) {
    if (!libVlcAvailable || !window.desktopAPI || !window.desktopAPI.playLibVlc ||
        !channel || state.playing.channelKey !== channel.key || state.playing.sourceIndex !== sourceIndex) return false;
    const source = (channel.sources || [])[sourceIndex];
    const url = source && safeHttpUrl(source.url);
    const policy = window.PlaybackEnginePolicy;
    const shouldTry = policy && policy.shouldAttemptAlternativeEngine({
      autoFailover: !!(state.settings && state.settings.autoFailover),
      preference: preferredPlaybackEngineForChannel(channel.key),
      activeEngine: state.playing.activeEngine,
      isHls: isHlsUrl(url),
      alternativeAlreadyTried: libVlcFallbackSources.has(sourceIndex),
      reason,
    });
    if (!shouldTry || !source || !url) return false;

    playbackSourceGeneration++;
    libVlcFallbackSources.add(sourceIndex);
    const requestId = playbackRequestId;
    clearStartupWatchdog();
    const failedEngine = state.playing.activeEngine === 'hls.js' ? 'HLS.js' : 'HTML5';
    finishPlaybackAttempt('failed', `${failedEngine} ${reason}; trying embedded libVLC`);
    beginPlaybackAttempt(channel, sourceIndex);
    try { if (hlsInstance) hlsInstance.destroy(); } catch (_) { /* best effort */ }
    hlsInstance = null;
    try { el.video.pause(); el.video.removeAttribute('src'); el.video.load(); } catch (_) {}
    libVlcIsPlaying = false;
    const fa = state.lang === 'fa';
    showToast(fa ? `${failedEngine} ناموفق بود؛ در حال امتحان libVLC داخل برنامه…` : `${failedEngine} failed; trying the embedded libVLC engine…`, 'warn');
    logEvent('warn', `Engine fallback: ${failedEngine} -> embedded libVLC on mirror ${sourceIndex + 1} (${reason})`);
    return startEmbeddedLibVlc(channel, sourceIndex, url, requestId);
  }

  function tryAlternativePlaybackFallback(channel, sourceIndex, reason) {
    return tryLibVlcPlaybackFallback(channel, sourceIndex, reason) ||
      tryNativePlaybackFallback(channel, sourceIndex, reason);
  }

  function tryNativePlaybackFallback(channel, sourceIndex, reason) {
    if (!channel || state.playing.channelKey !== channel.key || state.playing.sourceIndex !== sourceIndex) return false;
    const source = channel && (channel.sources || [])[sourceIndex];
    const url = source && safeHttpUrl(source.url);
    const policy = window.PlaybackEnginePolicy;
    const shouldTry = policy && policy.shouldAttemptAlternativeEngine({
      autoFailover: !!(state.settings && state.settings.autoFailover),
      preference: preferredPlaybackEngineForChannel(channel.key),
      activeEngine: state.playing.activeEngine,
      isHls: isHlsUrl(url),
      alternativeAlreadyTried: nativeFallbackSources.has(sourceIndex),
      reason,
    });
    if (!shouldTry || !source || !url) return false;

    playbackSourceGeneration++;
    nativeFallbackSources.add(sourceIndex);
    const previousEngine = state.playing.activeEngine;
    const requestId = playbackRequestId;
    clearStartupWatchdog();
    finishPlaybackAttempt('failed', `${previousEngine} ${reason}; trying native playback`);
    const stopPromise = previousEngine === 'libvlc' || activeLibVlcAttemptId ? stopEmbeddedLibVlc() : Promise.resolve();
    // stopEmbeddedLibVlc invalidates the old source generation as well. Keep the
    // generation after that stop so this fallback can finish, but reject it if a
    // newer same-source retry, mirror change, engine change, or stop supersedes it
    // while the asynchronous native stop is still pending.
    const fallbackGeneration = playbackSourceGeneration;
    const isCurrentFallback = () => fallbackGeneration === playbackSourceGeneration &&
      requestId === playbackRequestId && state.playing.channelKey === channel.key &&
      state.playing.sourceIndex === sourceIndex && state.playing.activeEngine === 'html5-native';
    const handleFallbackError = error => {
      console.warn('Native playback fallback failed:', error);
      failoverToNextMirror(channel, 'native-fallback-error');
    };
    try { if (hlsInstance) hlsInstance.destroy(); } catch (_) { /* best effort */ }
    hlsInstance = null;
    setActivePlaybackEngine('html5-native');
    const fa = state.lang === 'fa';
    logEvent('warn', `Engine fallback: ${previousEngine} -> native HTML video on mirror ${sourceIndex + 1} (${reason}); no background probe`);
    showToast(fa ? 'تغییر خودکار موتور پخش؛ همان منبع با پخش بومی امتحان می‌شود.' : 'Switching playback engine; retrying this source with native playback.', 'warn');
    Promise.resolve(stopPromise).then(() => {
      if (!isCurrentFallback()) return;
      const playPromise = playCurrentSource(channel, { forceNativeFallback: true, playbackRequestId: requestId });
      // playCurrentSource starts a new generation. Keep that generation for its
      // own rejection handler so a late error cannot fail over a newer attempt.
      const playGeneration = playbackSourceGeneration;
      return Promise.resolve(playPromise).catch(error => {
        if (playGeneration !== playbackSourceGeneration || requestId !== playbackRequestId ||
            state.playing.channelKey !== channel.key || state.playing.sourceIndex !== sourceIndex) return;
        handleFallbackError(error);
      });
    }).catch(error => {
      if (!isCurrentFallback()) return;
      handleFallbackError(error);
    });
    return true;
  }

  function getSourceLabel(source, index, total) {
    const base = source.label || `${t('source')} ${index + 1}`;
    return `${base} (${index + 1}/${total})`;
  }

  async function applyStreamHeadersForChannel(channel, source) {
    if (!window.desktopAPI || !window.desktopAPI.setStreamHeaders) return;
    const byHost = Object.create(null);
    // Put the selected host first so its rule is never truncated by the IPC cap.
    try {
      const host = new URL(source.url).hostname.toLowerCase();
      const headers = getEffectiveStreamHeaders(source);
      if (host) byHost[host] = { host, ua: headers.userAgent, referer: headers.referer, origin: headers.origin };
    } catch (_) { /* ignore */ }
    // Keep one explicit rule per channel host; empty values clear playlist headers.
    for (const item of (channel.sources || [])) {
      try {
        const host = new URL(item.url).hostname.toLowerCase();
        if (Object.prototype.hasOwnProperty.call(byHost, host)) continue;
        const headers = getEffectiveStreamHeaders(item);
        byHost[host] = { host, ua: headers.userAgent, referer: headers.referer, origin: headers.origin };
      } catch (_) { /* ignore */ }
    }

    try {
      await window.desktopAPI.setStreamHeaders({ rules: Object.values(byHost) });
    } catch (_) { /* ignore */ }
  }

  function updateFeaturedHero(channel) {
    const nameEl = document.getElementById('featuredHeroName');
    const subEl = document.getElementById('featuredHeroSub');
    const groupEl = document.getElementById('featuredHeroGroup');
    const qEl = document.getElementById('featuredHeroQuality');
    const epgEl = document.getElementById('featuredHeroEpg');
    const img = document.getElementById('featuredHeroImg');
    const fb = document.getElementById('featuredHeroFallback');
    const bg = document.getElementById('featuredHeroBg');
    const badge = document.getElementById('featuredHeroBadge');
    if (badge) badge.textContent = state.lang === 'fa' ? 'LIVE • پخش زنده' : 'LIVE • Now playing';
    if (!nameEl) return;
    if (!channel) {
      nameEl.textContent = state.lang === 'fa' ? 'یک کانال انتخاب کنید' : 'Select a channel';
      if (subEl) subEl.textContent = state.lang === 'fa' ? 'برای نمایش اطلاعات و پخش، یک کانال را از لیست انتخاب کنید' : 'Pick a channel from the list to start watching';
      if (groupEl) groupEl.textContent = (state.lang==='fa'?'گروه: ':'Group: ') + '—';
      if (qEl) qEl.textContent = (state.lang==='fa'?'کیفیت: ':'Quality: ') + '—';
      if (epgEl) epgEl.textContent = 'EPG: —';
      if (img) { img.style.display='none'; img.removeAttribute('src'); }
      if (fb) { fb.style.display='flex'; fb.textContent='4K'; }
      if (bg) bg.style.backgroundImage = '';
      return;
    }
    nameEl.textContent = channelDisplayName(channel) || channel.name || '—';
    const group = displayGroupName(channel.group || '') || '—';
    const q = channel.quality || '—';
    if (subEl) subEl.textContent = (state.lang==='fa' ? 'در حال نمایش در لیست / آماده پخش' : 'Ready to play / selected from list');
    if (groupEl) groupEl.textContent = (state.lang==='fa'?'گروه: ':'Group: ') + group;
    if (qEl) qEl.textContent = (state.lang==='fa'?'کیفیت: ':'Quality: ') + q;
    try {
      const nn = getNowNextForChannel(channel);
      if (epgEl) {
        if (nn && nn.now) epgEl.textContent = (state.lang==='fa'?'الان: ':'Now: ') + (nn.now.t || '—');
        else if (nn && nn.next) epgEl.textContent = (state.lang==='fa'?'بعدی: ':'Next: ') + (nn.next.t || '—');
        else epgEl.textContent = 'EPG: —';
      }
    } catch(_) { if (epgEl) epgEl.textContent = 'EPG: —'; }
    if (img && fb) {
      if (channel.logoUrl) {
        img.decoding = 'async';
        img.onload = () => {
          img.style.display = 'block';
          fb.style.display = 'none';
          if (bg) bg.style.backgroundImage = cssQuotedUrl(img.src);
        };
        img.onerror = () => { img.style.display='none'; fb.style.display='flex'; fb.textContent = channelInitial(channel.name); if (bg) bg.style.backgroundImage=''; };
        img.src = channel.logoUrl;
        fb.textContent = channelInitial(channel.name);
      } else {
        img.style.display='none'; img.removeAttribute('src'); fb.style.display='flex'; fb.textContent = channelInitial(channel.name);
        if (bg) bg.style.backgroundImage='';
      }
    }
  }

  function updateNowPlayingUI(channel, source, sourceIndex) {
    updateFeaturedHero(channel);
    if (!channel) {
      el.nowName.textContent = t('notPlayedYet');
      el.nowSub.textContent = '—';
      el.sourceInfo.textContent = '—';
      el.badgeLive.style.display = 'none';
      el.badgeQuality.style.display = 'none';
      el.badgeSource.style.display = 'none';
      el.nowLogoImg.style.display = 'none';
      el.nowLogoImg.src = '';
      el.nowLogoFallback.style.display = 'inline';
      el.nowLogoFallback.textContent = '4K';
      el.playerOverlay.classList.remove('hidden');
      el.overlayTitle.textContent = t('selectChannel');
      el.overlaySub.textContent = t('selectChannelSub');
      el.btnFavorite.textContent = '☆';
      el.btnFavorite.classList.remove('fav-on');
      return;
    }

    el.nowName.textContent = channelDisplayName(channel) || 'Channel';
    const group = displayGroupName(channel.group || '');
    const srcLabel = source ? getSourceLabel(source, sourceIndex, channel.sources.length) : '';
    el.nowSub.textContent = [group, srcLabel].filter(Boolean).join(' · ');
    el.sourceInfo.textContent = source ? `${t('source')}: ${source.url}` : '—';

    el.badgeLive.style.display = 'inline-flex';
    if (channel.quality) {
      el.badgeQuality.style.display = 'inline-block';
      el.badgeQuality.textContent = channel.quality;
    } else {
      el.badgeQuality.style.display = 'none';
    }
    el.badgeSource.style.display = 'inline-block';
    el.badgeSource.textContent = `${sourceIndex + 1}/${channel.sources.length}`;

    // Logo
    if (channel.logoUrl) {
      el.nowLogoImg.onload = () => { el.nowLogoImg.style.display = 'block'; el.nowLogoFallback.style.display = 'none'; };
      el.nowLogoImg.onerror = () => { el.nowLogoImg.style.display = 'none'; el.nowLogoFallback.style.display = 'inline'; };
      el.nowLogoImg.src = channel.logoUrl;
      el.nowLogoFallback.textContent = channelInitial(channel.name);
    } else {
      el.nowLogoImg.style.display = 'none';
      el.nowLogoImg.src = '';
      el.nowLogoFallback.style.display = 'inline';
      el.nowLogoFallback.textContent = channelInitial(channel.name);
    }

    // Favorite button
    const isFav = !!state.favorites[channel.key];
    el.btnFavorite.textContent = isFav ? '★' : '☆';
    el.btnFavorite.classList.toggle('fav-on', isFav);
    el.btnFavorite.style.color = isFav ? '#fbbf24' : '';

    el.playerOverlay.classList.add('hidden');
  }

  function markChannelSelected(key) {
    state.selectedChannelKey = key;
    // Update active class without full rerender
    el.channelList.querySelectorAll('.channel-item').forEach(item => {
      const k = item.getAttribute('data-ch-key');
      item.classList.toggle('active', k === key);
    });
  }

  function selectChannel(channelKey, autoplay) {
    const channel = getChannelByKey(channelKey);
    if (!channel) return;
    state.selectedChannelKey = channel.key;
    renderChannelList();
    updateChannelInfoPanel(channel);
    const src = (channel.sources || [])[state.playing.sourceIndex] || (channel.sources || [])[0] || null;
    const fav = !!state.favorites[channel.key];
    if (!(state.playing.channelKey === channel.key)) {
      updateNowPlayingUI(channel, src, state.playing.sourceIndex || 0);
      el.btnFavorite.textContent = fav ? '★' : '☆';
      el.btnFavorite.classList.toggle('fav-on', fav);
      setStatus(t('ready'));
    } else {
      updateNowPlayingUI(channel, src, state.playing.sourceIndex || 0);
      el.btnFavorite.textContent = fav ? '★' : '☆';
      el.btnFavorite.classList.toggle('fav-on', fav);
    }
    persist();
    if (autoplay) playChannelByKey(channel.key);
  }

  async function playChannelByKey(key, opts = {}) {
    const channel = getChannelByKey(key);
    if (!channel) return;

    // Parental lock (Android parity)
    if (refuseIfLocked(channel)) {
      selectChannel(key, false);
      return;
    }

    // An on-demand item that was watched part-way continues from its saved position.
    prepareVodResume(channel);

    const requestId = ++playbackRequestId;
    // A VOD item that was left mid-way keeps its position before the stream is torn down.
    recordVodProgress('switch').catch(() => {});
    if (state.playing.activeEngine === 'libvlc' || activeLibVlcAttemptId) stopEmbeddedLibVlc();
    finishPlaybackAttempt('interrupted', state.lang === 'fa' ? 'کانال عوض شد' : 'channel changed');
    clearStartupWatchdog();
    destroyHls();
    if (externalSubtitleElement && externalSubtitleChannelKey !== key) clearExternalSubtitleTrack(false);
    try { el.video.pause(); el.video.removeAttribute('src'); el.video.load(); } catch (_) {}
    state.selectedChannelKey = key;
    markChannelSelected(key);

    // reset failover state and session-only playback telemetry for the new channel
    state.playing.channelKey = key;
    resetPlaybackSession(key);
    updateChannelSubtitleSizeControl();
    applySubtitleStyle();
    updateChannelSubtitleDelayControl();
    applyVideoFitForCurrentChannel();
    applyChannelPlaybackEngineChoice();
    state.playing.failedSources = new Set();
    state.playing.reconnectsLeft = 0;
    nativeFallbackSources = new Set();
    libVlcFallbackSources = new Set();
    setActivePlaybackEngine('');
    applyVolumeForCurrentChannel();
    state.playing.sourceIndex = 0;
    state.playStats = emptyPlayStats(state.playing.activeEngine);
    renderPlayStats();

    // Smart mirror QoS: pick fastest mirror (desktop-feasible best-effort) before first attempt.
    if (state.settings && state.settings.smartMirrorQos && (channel.sources||[]).length > 1 && !Number.isFinite(opts.forceSourceIndex)) {
      try {
        const bestIdx = await pickBestMirrorIndex(channel, channel.sources);
        if (requestId !== playbackRequestId) return;
        if (Number.isFinite(bestIdx) && bestIdx >= 0 && bestIdx < (channel.sources||[]).length) {
          state.playing.sourceIndex = bestIdx;
        }
      } catch (_) {}
    } else if (Number.isFinite(opts.forceSourceIndex)) {
      state.playing.sourceIndex = Math.max(0, Math.min((channel.sources||[]).length - 1, Number(opts.forceSourceIndex)));
    }

    // Remember what was watched, not what the list happened to select.
    state.lastPlayed = { channelKey: channel.key, packId: channel.packId || state.activePackId, name: channel.name || '' };
    // Keep playback habits on this device and in the active local profile only.
    pushRecent(channel);
    recordLocalWatchHabit(channel);
    persist();
    renderSmartHome();

    // Update URL bar state / header
    const initialSource = (channel.sources||[])[state.playing.sourceIndex] || channel.sources[0];
    updateNowPlayingUI(channel, initialSource, state.playing.sourceIndex || 0);
    updateChannelInfoPanel(channel);
    logEvent('info', `Play request: ${channel.name || ''}`);

    await playCurrentSource(channel, { forceRestart: !!opts.forceRestart, playbackRequestId: requestId });
  }

  async function playCurrentSource(channel, opts = {}) {
    if (!channel) return;
    // Invalidate the old native attempt before the header IPC yields. Otherwise
    // its delayed events can still look current while a same-source retry is in
    // flight, and an older async start can race the replacement.
    if (activeLibVlcAttemptId) stopEmbeddedLibVlc();
    const sourceGeneration = ++playbackSourceGeneration;
    const requestId = Number.isInteger(opts.playbackRequestId) ? opts.playbackRequestId : playbackRequestId;
    const sources = channel.sources || [];
    if (sources.length === 0) {
      setActivePlaybackEngine('failed');
      showToast(t('noStream'), 'error');
      return;
    }

    // Find next non-failed source
    let idx = state.playing.sourceIndex;
    let guard = 0;
    while (guard < sources.length && state.playing.failedSources.has(idx)) {
      idx = (idx + 1) % sources.length;
      guard++;
    }
    if (guard >= sources.length) {
      setActivePlaybackEngine('failed');
      showToast(t('allMirrorsFailed'), 'error');
      setStatus(t('error'));
      return;
    }
    state.playing.sourceIndex = idx;
    subtitleUserSelection = !!(externalSubtitleElement && externalSubtitleChannelKey === channel.key);
    const source = sources[idx];

    updateNowPlayingUI(channel, source, idx);
    setStatus(t('playing') + ': ' + channel.name);
    beginPlaybackAttempt(channel, idx);

    await applyStreamHeadersForChannel(channel, source);
    if (sourceGeneration !== playbackSourceGeneration || requestId !== playbackRequestId ||
        state.playing.channelKey !== channel.key || state.playing.sourceIndex !== idx) return;

    destroyHls();
    el.video.pause();
    el.video.removeAttribute('src');
    el.video.load();

    const vlcOnlyUrl = libVlcOnlyUrl(source.url);
    if (vlcOnlyUrl) {
      if (startEmbeddedLibVlc(channel, idx, vlcOnlyUrl, requestId)) return;
      logEvent('warn', 'This link type needs the embedded libVLC engine, which is not available.');
      failoverToNextMirror(channel, 'libvlc-unavailable');
      return;
    }
    const url = safeHttpUrl(source.url);
    if (!url) {
      logEvent('warn', 'Rejected unsupported or malformed stream URL.');
      failoverToNextMirror(channel, 'invalid stream URL');
      return;
    }
    const useHls = isHlsUrl(url);
    const hlsSupported = !!(useHls && window.Hls && window.Hls.isSupported());
    const enginePolicy = window.PlaybackEnginePolicy;
    const preferredEngine = preferredPlaybackEngineForChannel(channel.key);
    const initialEngine = enginePolicy
      ? enginePolicy.selectInitialEngine({
          preference: preferredEngine,
          forceNativeFallback: !!opts.forceNativeFallback,
          isHls: useHls,
          hlsSupported,
          libVlcAvailable: !!libVlcAvailable,
          // Matroska/MPEG-TS files always fail in the browser engine first;
          // start libVLC directly instead of going through the error round-trip.
          directFileNeedsVlc: enginePolicy.directFilePrefersLibVlc(url),
        })
      : (opts.forceNativeFallback ? 'html5-native' : (hlsSupported ? 'hls.js' : 'html5-native'));
    setActivePlaybackEngine(initialEngine);

    if (initialEngine === 'libvlc') {
      if (startEmbeddedLibVlc(channel, idx, url, requestId)) return;
      setActivePlaybackEngine(hlsSupported ? 'hls.js' : 'html5-native');
    }

    // Prefer hls.js for m3u8 unless the user selected browser playback or recovery already retried natively.
    if (state.playing.activeEngine === 'hls.js' && hlsSupported) {
      const hlsConfig = getHlsConfig();
      const hls = new window.Hls({
        ...hlsConfig,
        xhrSetup: function(xhr /*, url */) {
          // Headers are handled by Electron main process webRequest interceptor.
          xhr.withCredentials = false;
        },
      });
      hlsInstance = hls;

      const subtitleEvents = window.Hls.Events;
      if (subtitleEvents.SUBTITLE_TRACKS_UPDATED) hls.on(subtitleEvents.SUBTITLE_TRACKS_UPDATED, () => populateHlsSubtitleTracks(hls));
      if (subtitleEvents.SUBTITLE_TRACK_SWITCH) hls.on(subtitleEvents.SUBTITLE_TRACK_SWITCH, () => {
        if (hlsInstance !== hls || !el.subtitleTrackSelect) return;
        const index = Number(hls.subtitleTrack);
        if (Number.isInteger(index) && index >= 0) {
          if (externalSubtitleElement) externalSubtitleElement.track.mode = 'disabled';
          el.subtitleTrackSelect.value = `hls:${index}`;
        } else if (externalSubtitleElement && externalSubtitleElement.track.mode === 'showing') {
          el.subtitleTrackSelect.value = 'external';
        } else {
          el.subtitleTrackSelect.value = 'off';
        }
        applySubtitleDelayToTracks();
      });
      if (subtitleEvents.SUBTITLE_FRAG_PROCESSED) hls.on(subtitleEvents.SUBTITLE_FRAG_PROCESSED, applySubtitleDelayToTracks);
      if (subtitleEvents.CUES_PARSED) hls.on(subtitleEvents.CUES_PARSED, applySubtitleDelayToTracks);

      // hls.js publishes the audio languages after MANIFEST_PARSED, and again when a level uses another audio group.
      if (subtitleEvents.AUDIO_TRACKS_UPDATED) hls.on(subtitleEvents.AUDIO_TRACKS_UPDATED, () => {
        if (hlsInstance !== hls) return;
        populateAudioTracks(hls);
        applyPreferredAudioTrack(hls);
      });

      let mediaErrorRecoveryAttempts = 0;

      hls.on(window.Hls.Events.MEDIA_ATTACHED, () => {
        hls.loadSource(url);
      });

      hls.on(window.Hls.Events.MANIFEST_PARSED, () => {
        populateQualityLevels(hls);
        populateAudioTracks(hls);
        applyMaxQualityCap(hls);
        applyPreferredTrackLanguages(hls);
        updatePlayStatsFromHls(hls);
        logEvent('good', 'Manifest parsed: ' + (channel.name || ''));
        const p = el.video.play();
        if (p && typeof p.catch === 'function') {
          p.catch((e) => {
            // Media-error recovery also rejects play(); the watchdog must survive that so libVLC gets its turn.
            if (!e || e.name !== 'NotAllowedError') return;
            logEvent('warn', 'Autoplay blocked: ' + (e && e.message ? e.message : e));
            // Don't auto-failover when the stream is ready but browser blocked autoplay.
            clearStartupWatchdog();
            showToast(state.lang==='fa' ? 'برای پخش دکمه Play را بزنید' : 'Press Play to start playback', 'warn');
          });
        }
      });
      hls.on(window.Hls.Events.LEVEL_SWITCHED, () => { syncQualityLabel(hls); updatePlayStatsFromHls(hls); });
      hls.on(window.Hls.Events.FRAG_BUFFERED, () => { updatePlayStatsFromHls(hls); });

      hls.on(window.Hls.Events.ERROR, (_event, data) => {
        if (hlsInstance !== hls || !data) return;
        if (data.fatal) {
          switch (data.type) {
            case window.Hls.ErrorTypes.NETWORK_ERROR: {
              const responseCode = Number(data.response && (data.response.code || data.response.status)) || 0;
              const failureReason = [401, 403, 404, 410, 429].includes(responseCode) ? `http-${responseCode}` : 'network';
              console.warn('[HLS] fatal network error', { responseCode, details: data.details });
              clearStartupWatchdog();
              hls.destroy();
              if (hlsInstance === hls) hlsInstance = null;
              failoverToNextMirror(channel, failureReason);
              break;
            }
            case window.Hls.ErrorTypes.MEDIA_ERROR:
              mediaErrorRecoveryAttempts++;
              if (mediaErrorRecoveryAttempts <= 1) {
                console.warn('[HLS] media error, trying recover', data);
                try { hls.recoverMediaError(); } catch (_) {
if (!tryAlternativePlaybackFallback(channel, idx, 'media')) {
                    clearStartupWatchdog();
                    hls.destroy();
                    if (hlsInstance === hls) hlsInstance = null;
                    failoverToNextMirror(channel, 'media');
                  }
                }
              } else if (!tryAlternativePlaybackFallback(channel, idx, 'media')) {
                clearStartupWatchdog();
                hls.destroy();
                if (hlsInstance === hls) hlsInstance = null;
                failoverToNextMirror(channel, 'media');
              }
              break;
            default:
              console.warn('[HLS] fatal error', data);
              if (!tryAlternativePlaybackFallback(channel, idx, 'unsupported')) {
                clearStartupWatchdog();
                hls.destroy();
                if (hlsInstance === hls) hlsInstance = null;
                failoverToNextMirror(channel, 'other');
              }
              break;
          }
        } else {
          // Non-fatal: if manifest/level loading keeps failing, the fatal path will follow.
          // We rely on the startup watchdog to cap total wait time.
        }
      });

      hls.attachMedia(el.video);
      // Fast startup watchdog: if playback hasn't started quickly, try next mirror.
      armStartupWatchdog(channel, idx, ((state.settings&&state.settings.buffer)==='high'?12000:((state.settings&&state.settings.buffer)==='low'?6000:8000)));
      return;
    }

    // Native / direct playback (mp4, etc., or Safari-like native HLS if any)
    const mediaUrl = safeMediaSourceUrl(url);
    if (!mediaUrl) {
      logEvent('warn', 'Rejected unsupported or malformed native media URL.');
      failoverToNextMirror(channel, 'invalid stream URL');
      return;
    }
    el.video.src = mediaUrl;
    el.video.load();
    armStartupWatchdog(channel, idx, ((state.settings&&state.settings.buffer)==='high'?12000:((state.settings&&state.settings.buffer)==='low'?6000:8000)));
    try {
      await el.video.play();
    } catch (e) {
      // Some browsers return promise rejection for autoplay; user can click play.
      // But if it's a real error, the 'error' event will also fire.
      const name = e && e.name ? e.name : '';
      const msg = e && e.message ? String(e.message) : '';
      console.warn('play() rejected:', e);
      if (name === 'NotAllowedError' || /not allowed|user gesture|autoplay/i.test(msg)) {
        clearStartupWatchdog();
        showToast(state.lang==='fa' ? 'برای پخش دکمه Play را بزنید' : 'Press Play to start playback', 'warn');
      }
    }
  }

  function playbackTroubleshootingHint(reason, channel = null) {
    const code = String(reason || '').toLowerCase();
    const fa = state.lang === 'fa';
    let hint;
    if (fa) {
      if (code.includes('http-401') || code.includes('http-403')) hint = 'سرور دسترسی را نپذیرفت (401/403). اعتبار لینک و هدرهای موردنیاز ارائه‌دهنده را بررسی کنید؛ فقط از مقادیر مجاز ارائه‌دهنده استفاده کنید.';
      else if (code.includes('http-404') || code.includes('http-410')) hint = 'سرور این نشانی را پیدا نکرد (404/410)؛ احتمالاً لینک حذف یا منقضی شده است.';
      else if (code.includes('http-429')) hint = 'سرور درخواست‌های زیادی دریافت کرده است (429)؛ کمی بعد دوباره امتحان کنید.';
      else if (code.includes('network') || code.includes('timeout')) hint = 'اتصال اینترنت/VPN و دسترس‌پذیری منبع را بررسی کنید؛ سپس آینهٔ دیگری را امتحان کنید.';
      else if (code.includes('media') || code.includes('decode')) hint = 'احتمال ناسازگاری کدک یا خرابی استریم وجود دارد؛ آینه یا کیفیت دیگری را امتحان کنید.';
      else if (code.includes('invalid')) hint = 'نشانی این منبع نامعتبر یا پشتیبانی‌نشده است؛ پلی‌لیست را بررسی کنید.';
      else hint = 'پخش با این آینه ناموفق بود؛ اینترنت را بررسی و آینهٔ دیگری را انتخاب کنید.';
    } else {
      if (code.includes('http-401') || code.includes('http-403')) hint = 'The server denied access (401/403). Check the link and provider-required headers using values from your provider.';
      else if (code.includes('http-404') || code.includes('http-410')) hint = 'The server could not find this URL (404/410); it may be removed or expired.';
      else if (code.includes('http-429')) hint = 'The server is rate-limiting requests (429); wait before trying again.';
      else if (code.includes('network') || code.includes('timeout')) hint = 'Check internet/VPN and stream availability, then try another mirror.';
      else if (code.includes('media') || code.includes('decode')) hint = 'The stream may use an unsupported codec or be damaged; try another mirror or quality.';
      else if (code.includes('invalid')) hint = 'This source URL is invalid or unsupported; check the playlist entry.';
      else hint = 'Playback failed on this mirror; check the connection and try another mirror.';
    }
    const health = channel && state.channelHealth && state.channelHealth[channel.key];
    const probes = health && Date.now() - Number(health.checkedAt || 0) < 30 * 60 * 1000 ? health.mirrors : null;
    if (Array.isArray(probes) && probes.length > 1) {
      const reachable = probes.filter(item => item.status === 'ok');
      const definiteFails = probes.filter(item => item.status === 'http' || item.status === 'timeout');
      if (reachable.length) hint += fa
        ? ` آزمون قبلی آینهٔ شمارهٔ ${reachable[0].sourceIndex + 1} را پاسخ‌گو دید؛ آن را امتحان کنید (این آزمون موفقیت پخش را تضمین نمی‌کند).`
        : ` A previous probe reached mirror #${reachable[0].sourceIndex + 1}; try it (a probe does not guarantee playable video).`;
      else if (definiteFails.length === probes.length) hint += fa
        ? ' هیچ آینه‌ای پاسخ نداده؛ شبکه/VPN یا اختلال هم‌زمان سرویس‌دهنده را بررسی کنید.'
        : ' No mirror responded; check the local network/VPN or a provider-wide outage.';
      else hint += fa
        ? ' نتیجهٔ آزمون آینه‌ها قطعی نیست؛ CORS و محدودیت شبکه می‌توانند مانع بررسی شوند.'
        : ' Mirror probe results are inconclusive; CORS and network restrictions can interfere.';
    }
    return hint;
  }

  // The list can be refreshed, or receive its extra mirrors, while a channel is playing. Continue with
  // the new links and carry over which of them already failed.
  function adoptCurrentSources(channel) {
    const fresh = getChannelByKey(channel.key);
    if (!fresh || fresh === channel || !Array.isArray(fresh.sources) || !fresh.sources.length) return channel;
    const newIndex = index => fresh.sources.findIndex(source => source.url === (channel.sources[index] || {}).url);
    const remap = set => new Set([...set].map(newIndex).filter(index => index >= 0));
    state.playing.failedSources = remap(state.playing.failedSources);
    nativeFallbackSources = remap(nativeFallbackSources);
    libVlcFallbackSources = remap(libVlcFallbackSources);
    state.playing.sourceIndex = newIndex(state.playing.sourceIndex); // -1: the old link is gone
    return fresh;
  }

  function reconnectAfterDrop(channel, reason) {
    const delay = [15000, 6000, 1500][--state.playing.reconnectsLeft];
    const requestId = playbackRequestId;
    const sourceGeneration = playbackSourceGeneration;
    const sourceIndex = state.playing.sourceIndex;
    const engine = state.playing.activeEngine;
    logEvent('warn', `Playback dropped (${reason}); reconnecting in ${delay} ms: ${channel.name || channel.key}`);
    const text = state.lang === 'fa' ? 'اتصال قطع شد؛ در حال وصل شدن دوباره…' : 'Connection lost; reconnecting…';
    showToast(text, 'warn');
    setStatus(text);
    setTimeout(() => {
      if (requestId === playbackRequestId && sourceGeneration === playbackSourceGeneration &&
          sourceIndex === state.playing.sourceIndex && engine === state.playing.activeEngine &&
          state.playing.channelKey === channel.key) {
        playCurrentSource(getChannelByKey(channel.key) || channel, { playbackRequestId: requestId });
      }
    }, delay);
  }

  function wasPlayingWell() {
    return state.playing.startedAt > 0 && Date.now() - state.playing.startedAt > 30000;
  }

  // A finished recording must not restart, but a live connection that the server closed must.
  function isFinishedRecording(channel) {
    const url = String(((channel.sources || [])[state.playing.sourceIndex] || {}).url || '');
    return isHlsUrl(url) || /\.(?:mp4|mkv|avi|mov|webm|m4v|wmv|flv|mp3|m4a|aac|ogg)(?:[?#]|$)/i.test(url);
  }

  function failoverToNextMirror(channel, reason) {
    if (!channel || state.playing.channelKey !== channel.key || !channel.sources || channel.sources.length === 0) return;
    playbackSourceGeneration++;
    const reasonText = reason ? String(reason) : 'unknown';
    channel = adoptCurrentSources(channel);
    const total = channel.sources.length;
    const current = state.playing.sourceIndex;
    const wasStable = wasPlayingWell();
    state.playing.startedAt = 0;
    if (state.playing.activeEngine === 'libvlc' || activeLibVlcAttemptId) stopEmbeddedLibVlc();
    finishPlaybackAttempt(reasonText === 'manual' ? 'interrupted' : 'failed', reasonText === 'manual' ? (state.lang==='fa'?'تعویض دستی':'manual switch') : reasonText);

    if (!state.settings.autoFailover && reasonText !== 'manual') {
      setActivePlaybackEngine('failed');
      setStatus(t('error') + ' [' + reasonText + ']');
      showToast((state.lang==='fa' ? 'پخش ناموفق بود. ' : 'Playback failed. ') + playbackTroubleshootingHint(reasonText, channel), 'error');
      logEvent('error', `Playback failed (${reasonText}) on mirror ${current + 1}/${total} for ${channel.name || channel.key}`);
      return;
    }

    if (reasonText !== 'manual' && wasStable) {
      // It played fine until now, so this is a dropped connection, not a dead channel: forget the
      // old failures and reconnect. A link the server now refuses goes straight to the next mirror.
      state.playing.failedSources = new Set();
      nativeFallbackSources = new Set();
      libVlcFallbackSources = new Set();
      state.playing.reconnectsLeft = 3;
      if (current >= 0 && !reasonText.startsWith('http-4')) { reconnectAfterDrop(channel, reasonText); return; }
    }

    if (current >= 0) state.playing.failedSources.add(current);
    const failedCount = state.playing.failedSources.size;
    logEvent('warn', `Failover (${reasonText}) mirror ${current + 1}/${total} for ${channel.name || channel.key}`);

    if (failedCount >= total && state.playing.reconnectsLeft > 0 && reasonText !== 'manual' && !reasonText.startsWith('http-4')) {
      // The internet connection itself may be down: give it time to return before giving up.
      state.playing.failedSources = new Set();
      nativeFallbackSources = new Set();
      libVlcFallbackSources = new Set();
      state.playing.sourceIndex = Math.max(0, current);
      reconnectAfterDrop(channel, reasonText);
      return;
    }

    if (failedCount >= total) {
      setActivePlaybackEngine('failed');
      showToast((state.lang==='fa' ? 'همهٔ آینه‌ها ناموفق بودند. ' : 'All mirrors failed. ') + playbackTroubleshootingHint(reasonText, channel), 'error');
      setStatus(t('error') + ': ' + t('allMirrorsFailed'));
      logEvent('error', `All mirrors failed for ${channel.name || channel.key}`);
      return;
    }

    // Move to next
    let next = (current + 1) % total;
    let guard = 0;
    while (guard < total && state.playing.failedSources.has(next)) {
      next = (next + 1) % total;
      guard++;
    }
    state.playing.sourceIndex = next;
    showToast(t('tryingMirror') + ` (${next + 1}/${total})`);
    playCurrentSource(channel);
  }

  function applyMaxQualityCap(hls) {
    try {
      const cap = getEffectiveMaxQualityHeight();
      if (!hls || !cap || !Array.isArray(hls.levels) || !hls.levels.length) return;
      // find highest level <= cap
      let maxIdx = -1;
      for (let i = 0; i < hls.levels.length; i++) {
        const h = Number(hls.levels[i].height || 0);
        if (h > 0 && h <= cap) maxIdx = i;
      }
      if (maxIdx >= 0) {
        hls.autoLevelCapping = maxIdx;
      } else if (hls.levels.every(level => Number(level.height) > 0)) {
        // Every quality is above the limit: the lowest one is the closest to what was asked for.
        hls.autoLevelCapping = 0;
      }
    } catch (_) {}
  }

  function clearExternalSubtitleTrack(refreshOptions = true) {
    if (externalSubtitleElement) {
      try { externalSubtitleElement.remove(); } catch (_) {}
      externalSubtitleElement = null;
    }
    if (externalSubtitleObjectUrl) {
      try { URL.revokeObjectURL(externalSubtitleObjectUrl); } catch (_) {}
      externalSubtitleObjectUrl = '';
    }
    externalSubtitleChannelKey = '';
    if (refreshOptions) {
      if (hlsInstance) populateHlsSubtitleTracks(hlsInstance);
      else populateNativeSubtitleTracks();
    }
  }

  async function loadExternalSubtitleFile(file) {
    if (!file) return;
    if (!state.playing.channelKey) {
      showToast(t('externalSubtitleNeedPlayback'), 'warn');
      return;
    }
    if (state.playing.activeEngine === 'libvlc') {
      showToast(state.lang === 'fa' ? 'زیرنویس محلی با موتور libVLC تعبیه‌شده قابل استفاده نیست.' : 'Local subtitles are not available with the embedded libVLC engine.', 'warn');
      return;
    }
    if (Number(file.size) > 4 * 1024 * 1024) {
      showToast(t('externalSubtitleTooLarge'), 'error');
      return;
    }
    try {
      const webVtt = window.SubtitleTrackPolicy.subtitleTextToWebVtt(file.name, await file.text());
      clearExternalSubtitleTrack(false);
      externalSubtitleObjectUrl = URL.createObjectURL(new Blob([webVtt], { type: 'text/vtt;charset=utf-8' }));
      const trackElement = document.createElement('track');
      trackElement.kind = 'subtitles';
      trackElement.label = String(file.name || 'Local subtitle').slice(0, 120);
      trackElement.srclang = 'und';
      trackElement.default = true;
      trackElement.src = externalSubtitleObjectUrl;
      externalSubtitleElement = trackElement;
      externalSubtitleChannelKey = state.playing.channelKey || '';
      const selectExternalTrack = () => {
        if (externalSubtitleElement !== trackElement) return;
        subtitleUserSelection = true;
        try { if (trackElement.track) trackElement.track.mode = 'showing'; } catch (_) {}
        if (hlsInstance) {
          try { hlsInstance.subtitleTrack = -1; if ('subtitleDisplay' in hlsInstance) hlsInstance.subtitleDisplay = false; } catch (_) {}
          if (el.subtitleTrackSelect) el.subtitleTrackSelect.value = 'external';
          populateHlsSubtitleTracks(hlsInstance);
        } else {
          populateNativeSubtitleTracks();
          if (el.subtitleTrackSelect) el.subtitleTrackSelect.value = 'external';
        }
        applySubtitleDelayToTracks();
        showToast(t('externalSubtitleLoaded'), 'good');
      };
      trackElement.addEventListener('load', selectExternalTrack, { once: true });
      trackElement.addEventListener('error', () => {
        if (externalSubtitleElement !== trackElement) return;
        clearExternalSubtitleTrack(true);
        showToast(t('externalSubtitleReadFailed'), 'error');
      }, { once: true });
      el.video.appendChild(trackElement);
      try { if (trackElement.track) trackElement.track.mode = 'showing'; } catch (_) {}
      // Track load events are asynchronous; wire the selector now so HLS track updates preserve it.
      subtitleUserSelection = true;
      if (el.subtitleTrackSelect) el.subtitleTrackSelect.value = 'external';
      if (hlsInstance) populateHlsSubtitleTracks(hlsInstance);
      else populateNativeSubtitleTracks();
      applySubtitleDelayToTracks();
    } catch (error) {
      console.warn('Could not load local subtitle:', error);
      showToast(error instanceof RangeError ? t('externalSubtitleTooLarge') : t('externalSubtitleInvalid'), 'error');
    }
  }

  function resetSubtitleTrackOptions() {
    if (!el.subtitleTrackSelect) return;
    el.subtitleTrackSelect.replaceChildren();
    const useDefault = document.createElement('option');
    useDefault.value = 'default';
    useDefault.textContent = t('subtitleDefault');
    el.subtitleTrackSelect.appendChild(useDefault);
    const off = document.createElement('option');
    off.value = 'off';
    off.textContent = t('subtitleOff');
    el.subtitleTrackSelect.appendChild(off);
  }

  function addSubtitleTrackOption(value, track, index, kind) {
    const option = document.createElement('option');
    option.value = value;
    option.textContent = window.SubtitleTrackPolicy.subtitleTrackLabel(track, index, kind);
    el.subtitleTrackSelect.appendChild(option);
  }

  function effectiveSubtitleSizeForCurrentChannel() {
    return window.SubtitleTrackPolicy.subtitleSizeForChannel(
      state.settings.subtitleSizesByChannel,
      currentSubtitleDelayChannelKey(),
      state.settings.subtitleSize,
    );
  }

  function updateChannelSubtitleSizeControl() {
    if (!el.settingChannelSubtitleSize) return;
    const key = currentSubtitleDelayChannelKey();
    const preferences = state.settings.subtitleSizesByChannel || {};
    const hasOverride = !!key && Object.prototype.hasOwnProperty.call(preferences, key);
    el.settingChannelSubtitleSize.disabled = !key;
    el.settingChannelSubtitleSize.value = hasOverride
      ? window.SubtitleTrackPolicy.subtitleSizeForChannel(preferences, key, state.settings.subtitleSize)
      : 'default';
  }

  function applySubtitleStyle() {
    const size = window.SubtitleTrackPolicy.subtitleFontSizePx(effectiveSubtitleSizeForCurrentChannel());
    let style = document.getElementById('subtitleCueStyle');
    if (!style) {
      style = document.createElement('style');
      style.id = 'subtitleCueStyle';
      document.head.appendChild(style);
    }
    style.textContent = `#video::cue { font-size: ${size}px; }`;
  }

  function currentSubtitleDelayChannelKey() {
    return state.playing.channelKey || state.selectedChannelKey;
  }

  function effectiveSubtitleDelayForCurrentChannel() {
    return window.SubtitleTrackPolicy.subtitleDelayForChannel(
      state.settings.subtitleDelayByChannel,
      currentSubtitleDelayChannelKey(),
      state.settings.subtitleDelayMs,
    );
  }

  function updateChannelSubtitleDelayControl() {
    if (!el.settingChannelSubtitleDelay) return;
    const key = currentSubtitleDelayChannelKey();
    const delay = effectiveSubtitleDelayForCurrentChannel();
    el.settingChannelSubtitleDelay.disabled = !key;
    el.settingChannelSubtitleDelay.value = String(delay);
    if (el.settingChannelSubtitleDelayValue) el.settingChannelSubtitleDelayValue.value = `${delay} ms`;
    if (el.btnResetChannelSubtitleDelay) {
      el.btnResetChannelSubtitleDelay.disabled = !key || !Object.prototype.hasOwnProperty.call(state.settings.subtitleDelayByChannel || {}, key);
    }
  }

  function applySubtitleDelayToTracks() {
    if (!el.video || !el.video.textTracks) return;
    const delay = effectiveSubtitleDelayForCurrentChannel();
    const tracks = el.video.textTracks;
    for (let i = 0; i < tracks.length; i += 1) {
      const track = tracks[i];
      if (!track || !['subtitles', 'captions'].includes(String(track.kind || '').toLowerCase())) continue;
      try { subtitleCueDelayController(track.cues, delay); } catch (_) {}
    }
  }

  function attachNativeSubtitleTrackEvents(track) {
    if (!track || observedNativeSubtitleTracks.has(track) || typeof track.addEventListener !== 'function') return;
    observedNativeSubtitleTracks.add(track);
    track.addEventListener('cuechange', applySubtitleDelayToTracks);
  }

  function nativeSubtitleTracks() {
    if (!el.video || !el.video.textTracks) return [];
    const tracks = el.video.textTracks;
    const result = [];
    for (let i = 0; i < tracks.length; i += 1) {
      const track = tracks[i];
      if (!track || !['subtitles', 'captions'].includes(String(track.kind || '').toLowerCase())) continue;
      attachNativeSubtitleTrackEvents(track);
      result.push({ track, nativeIndex: i });
    }
    return result;
  }

  function setNativeSubtitleTrack(index) {
    const entries = nativeSubtitleTracks();
    entries.forEach((entry, listIndex) => {
      try { entry.track.mode = listIndex === index ? 'showing' : 'disabled'; } catch (_) {}
    });
    applySubtitleDelayToTracks();
  }

  function nativeAudioTracks() {
    const tracks = el.video && el.video.audioTracks;
    if (!tracks || typeof tracks.length !== 'number') return [];
    const result = [];
    for (let i = 0; i < tracks.length; i += 1) {
      const track = tracks[i];
      if (!track) continue;
      if (!nativeAudioTrackDefaults.has(track)) nativeAudioTrackDefaults.set(track, !!track.enabled);
      result.push(track);
    }
    return result;
  }

  function setNativeAudioTrack(index) {
    nativeAudioTracks().forEach((track, listIndex) => {
      try {
        track.enabled = index >= 0 ? listIndex === index : nativeAudioTrackDefaults.get(track);
      } catch (_) {}
    });
  }

  function preferredSubtitleLanguageForCurrentChannel() {
    return window.SubtitleTrackPolicy.preferredSubtitleLanguageForChannel(
      state.settings.subtitleLanguagesByChannel,
      state.playing.channelKey || state.selectedChannelKey,
      state.settings.preferredSubtitleLang,
    );
  }

  function applyVideoFitForCurrentChannel() {
    const channelKey = state.playing.channelKey || state.selectedChannelKey;
    const preferences = state.settings.videoFitByChannel;
    const hasChannelOverride = !!channelKey && preferences && Object.prototype.hasOwnProperty.call(preferences, channelKey);
    const mode = window.VideoFitPolicy.videoFitModeForChannel(preferences, channelKey, state.settings.videoFitMode);
    if (el.video) el.video.style.objectFit = mode;
    if (el.videoFitSelect) el.videoFitSelect.value = hasChannelOverride ? mode : 'default';
  }

  function applyVolumeForCurrentChannel() {
    const channelKey = state.playing.channelKey || state.selectedChannelKey;
    const volume = window.ChannelVolumePolicy.volumeForChannel(
      state.settings.volumeByChannel,
      channelKey,
      state.settings.defaultVolume,
    );
    if (el.volumeRange) el.volumeRange.value = String(volume);
    if (state.playing.activeEngine === 'libvlc') {
      if (window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'set-volume', value: volume, attemptId: activeLibVlcAttemptId }).catch(() => {});
    } else if (el.video) {
      el.video.volume = volume / 100;
    }
    syncMuteButton();
  }

  function rememberCurrentVolumePreference(volume) {
    const channelKey = state.playing.channelKey || state.selectedChannelKey;
    const normalized = window.ChannelVolumePolicy.normalizeVolume(volume);
    if (channelKey) {
      state.settings.volumeByChannel = window.ChannelVolumePolicy.setVolumeForChannel(
        state.settings.volumeByChannel,
        channelKey,
        normalized,
      );
    } else {
      state.settings.defaultVolume = normalized;
      if (el.settingDefaultVolume) el.settingDefaultVolume.value = String(normalized);
      if (el.settingDefaultVolumeValue) el.settingDefaultVolumeValue.value = `${normalized}%`;
    }
  }

  function preferredPlaybackEngineForChannel(channelKey = state.playing.channelKey || state.selectedChannelKey) {
    const globalEngine = window.PlaybackEnginePolicy
      ? window.PlaybackEnginePolicy.normalizeEnginePreference(state.settings.playbackEngine)
      : 'auto';
    return window.ChannelPlaybackEnginePolicy.engineForChannel(
      state.settings.playbackEnginesByChannel,
      channelKey,
      globalEngine,
    );
  }

  function applyChannelPlaybackEngineChoice() {
    const channelKey = state.playing.channelKey || state.selectedChannelKey;
    const preferences = state.settings.playbackEnginesByChannel;
    const hasOverride = !!channelKey && preferences && Object.prototype.hasOwnProperty.call(preferences, channelKey);
    if (el.channelPlaybackEngineSelect) {
      el.channelPlaybackEngineSelect.value = hasOverride
        ? window.ChannelPlaybackEnginePolicy.engineForChannel(preferences, channelKey, state.settings.playbackEngine)
        : 'default';
      el.channelPlaybackEngineSelect.disabled = !channelKey;
    }
  }

  function preferredAudioLanguageForCurrentChannel() {
    return window.SubtitleTrackPolicy.preferredSubtitleLanguageForChannel(
      state.settings.audioLanguagesByChannel,
      state.playing.channelKey || state.selectedChannelKey,
      state.settings.preferredAudioLang || 'off',
    );
  }

  function populateNativeSubtitleTracks() {
    if (!el.subtitleTrackSelect || hlsInstance) return;
    const currentValue = el.subtitleTrackSelect.value;
    const entries = nativeSubtitleTracks();
    resetSubtitleTrackOptions();
    entries.forEach((entry, index) => {
      const isExternal = entry.track === (externalSubtitleElement && externalSubtitleElement.track);
      addSubtitleTrackOption(isExternal ? 'external' : `native:${entry.nativeIndex}`, entry.track, index, isExternal ? (state.lang === 'fa' ? 'زیرنویس محلی' : 'Local subtitle') : (state.lang === 'fa' ? 'زیرنویس' : 'Subtitle'));
    });
    el.subtitleTrackSelect.disabled = entries.length === 0;

    let selected = -1;
    if (subtitleUserSelection && currentValue === 'external' && externalSubtitleElement) {
      selected = entries.findIndex(entry => entry.track === externalSubtitleElement.track);
    } else if (subtitleUserSelection && currentValue.startsWith('native:')) {
      const current = Number(currentValue.slice(7));
      selected = entries.findIndex(entry => entry.nativeIndex === current);
    } else if (!subtitleUserSelection) {
      selected = window.SubtitleTrackPolicy.findPreferredSubtitleIndex(entries.map(entry => entry.track), preferredSubtitleLanguageForCurrentChannel());
    }
    if (selected >= 0) {
      const selectedTrack = entries[selected].track;
      el.subtitleTrackSelect.value = selectedTrack === (externalSubtitleElement && externalSubtitleElement.track)
        ? 'external'
        : `native:${entries[selected].nativeIndex}`;
      setNativeSubtitleTrack(selected);
    } else {
      el.subtitleTrackSelect.value = 'off';
      setNativeSubtitleTrack(-1);
    }
  }

  function populateHlsSubtitleTracks(hls) {
    if (!el.subtitleTrackSelect || !hls || hlsInstance !== hls) return;
    const currentValue = el.subtitleTrackSelect.value;
    const tracks = Array.isArray(hls.subtitleTracks) ? hls.subtitleTracks : [];
    resetSubtitleTrackOptions();
    tracks.forEach((track, index) => addSubtitleTrackOption(`hls:${index}`, track, index, state.lang === 'fa' ? 'زیرنویس' : 'Subtitle'));
    const hasExternalSubtitle = !!(externalSubtitleElement && externalSubtitleElement.track);
    if (hasExternalSubtitle) addSubtitleTrackOption('external', { label: externalSubtitleElement.label }, tracks.length, state.lang === 'fa' ? 'زیرنویس محلی' : 'Local subtitle');
    el.subtitleTrackSelect.disabled = tracks.length === 0 && !hasExternalSubtitle;

    let selected = -1;
    let externalSelected = false;
    if (subtitleUserSelection && currentValue === 'external' && hasExternalSubtitle) {
      externalSelected = true;
    } else if (subtitleUserSelection && currentValue.startsWith('hls:')) {
      const current = Number(currentValue.slice(4));
      selected = Number.isInteger(current) && current >= 0 && current < tracks.length ? current : -1;
    } else if (!subtitleUserSelection) {
      selected = window.SubtitleTrackPolicy.findPreferredSubtitleIndex(tracks, preferredSubtitleLanguageForCurrentChannel());
    }
    try {
      hls.subtitleTrack = externalSelected ? -1 : selected;
      if ('subtitleDisplay' in hls) hls.subtitleDisplay = selected >= 0 && !externalSelected;
      if (hasExternalSubtitle) externalSubtitleElement.track.mode = externalSelected ? 'showing' : 'disabled';
    } catch (_) {}
    el.subtitleTrackSelect.value = externalSelected ? 'external' : (selected >= 0 ? `hls:${selected}` : 'off');
    applySubtitleDelayToTracks();
  }

  function rememberSubtitlePreference(track) {
    const channelKey = state.playing.channelKey || state.selectedChannelKey;
    if (!channelKey) return;
    const value = track ? (track.lang || track.language || track.name || track.label || 'off') : 'off';
    state.settings.subtitleLanguagesByChannel = window.SubtitleTrackPolicy.setSubtitleLanguageForChannel(
      state.settings.subtitleLanguagesByChannel,
      channelKey,
      value,
    );
    persist();
  }

  function applySubtitleTrackSelection(value, userInitiated = false) {
    if (userInitiated) subtitleUserSelection = true;
    const selectedValue = String(value || 'off');
    if (selectedValue === 'default') {
      const channelKey = state.playing.channelKey || state.selectedChannelKey;
      state.settings.subtitleLanguagesByChannel = window.SubtitleTrackPolicy.clearSubtitleLanguageForChannel(
        state.settings.subtitleLanguagesByChannel,
        channelKey,
      );
      if (userInitiated) persist();
      subtitleUserSelection = false;
      applyPreferredSubtitleTrack();
      return;
    }
    if (selectedValue === 'external' && externalSubtitleElement) {
      if (hlsInstance) {
        try { hlsInstance.subtitleTrack = -1; if ('subtitleDisplay' in hlsInstance) hlsInstance.subtitleDisplay = false; } catch (_) {}
        try { externalSubtitleElement.track.mode = 'showing'; } catch (_) {}
      } else {
        const entries = nativeSubtitleTracks();
        setNativeSubtitleTrack(entries.findIndex(entry => entry.track === externalSubtitleElement.track));
      }
      try { externalSubtitleElement.track.mode = 'showing'; } catch (_) {}
      if (el.subtitleTrackSelect) el.subtitleTrackSelect.value = 'external';
      applySubtitleDelayToTracks();
      return;
    }
    if (hlsInstance) {
      const tracks = Array.isArray(hlsInstance.subtitleTracks) ? hlsInstance.subtitleTracks : [];
      const index = selectedValue.startsWith('hls:') ? Number(selectedValue.slice(4)) : -1;
      const validIndex = Number.isInteger(index) && index >= 0 && index < tracks.length ? index : -1;
      try {
        hlsInstance.subtitleTrack = validIndex;
        if ('subtitleDisplay' in hlsInstance) hlsInstance.subtitleDisplay = validIndex >= 0;
        if (externalSubtitleElement) externalSubtitleElement.track.mode = 'disabled';
      } catch (_) {}
      if (userInitiated) rememberSubtitlePreference(validIndex >= 0 ? tracks[validIndex] : null);
      if (el.subtitleTrackSelect) el.subtitleTrackSelect.value = validIndex >= 0 ? `hls:${validIndex}` : 'off';
    } else {
      const entries = nativeSubtitleTracks();
      const nativeIndex = selectedValue.startsWith('native:') ? Number(selectedValue.slice(7)) : -1;
      const entryIndex = entries.findIndex(entry => entry.nativeIndex === nativeIndex);
      setNativeSubtitleTrack(entryIndex);
      if (userInitiated) rememberSubtitlePreference(entryIndex >= 0 ? entries[entryIndex].track : null);
      if (el.subtitleTrackSelect) el.subtitleTrackSelect.value = entryIndex >= 0 ? `native:${nativeIndex}` : 'off';
    }
    applySubtitleDelayToTracks();
  }

  function applyPreferredSubtitleTrack() {
    subtitleUserSelection = false;
    if (hlsInstance) populateHlsSubtitleTracks(hlsInstance);
    else populateNativeSubtitleTracks();
  }

  function applyPreferredAudioTrack(hls) {
    const prefAudio = preferredAudioLanguageForCurrentChannel();
    const audioTracks = hls && Array.isArray(hls.audioTracks) ? hls.audioTracks : nativeAudioTracks();
    if (!audioTracks.length) return;
    const idx = prefAudio === 'off' ? -1 : window.SubtitleTrackPolicy.findPreferredSubtitleIndex(audioTracks, prefAudio);
    if (!hls) setNativeAudioTrack(idx);
    else {
      // hls.js has no "no choice" value: going back to the default means picking the stream's default track.
      const target = idx >= 0 ? idx : audioTracks.findIndex(track => track.default);
      if (target >= 0 && hls.audioTrack !== target) hls.audioTrack = target;
    }
    if (el.audioTrackSelect) el.audioTrackSelect.value = String(idx);
  }

  function applyPreferredTrackLanguages(hls) {
    try {
      applyPreferredAudioTrack(hls);
      if (hls) {
        populateHlsSubtitleTracks(hls);
      } else {
        populateAudioTracks(null);
        populateNativeSubtitleTracks();
      }
    } catch (_) {}
  }

  function populateQualityLevels(hls) {
    if (!el.qualitySelect) return;
    const levels = (hls && hls.levels) || [];
    el.qualitySelect.innerHTML = '';
    const optAuto = document.createElement('option');
    optAuto.value = 'auto';
    optAuto.textContent = 'Auto';
    el.qualitySelect.appendChild(optAuto);
    levels.forEach((lvl, i) => {
      const o = document.createElement('option');
      o.value = String(i);
      const h = lvl.height ? `${lvl.height}p` : '';
      const br = lvl.bitrate ? `${Math.round(lvl.bitrate/1000)}k` : '';
      o.textContent = [h, br].filter(Boolean).join(' · ') || `Level ${i+1}`;
      el.qualitySelect.appendChild(o);
    });
    el.qualitySelect.value = 'auto';
  }

  function populateAudioTracks(hls) {
    if (!el.audioTrackSelect) return;
    const tracks = hls && Array.isArray(hls.audioTracks) ? hls.audioTracks : nativeAudioTracks();
    el.audioTrackSelect.innerHTML = '';
    const optDef = document.createElement('option');
    optDef.value = '-1';
    optDef.textContent = state.lang === 'fa' ? 'پیش‌فرض' : 'Default';
    el.audioTrackSelect.appendChild(optDef);
    tracks.forEach((track, index) => {
      const option = document.createElement('option');
      option.value = String(index);
      option.textContent = track.name || track.lang || track.language || track.label || `Audio ${index + 1}`;
      el.audioTrackSelect.appendChild(option);
    });
    el.audioTrackSelect.disabled = tracks.length === 0;
  }

  function syncQualityLabel(hls) {
    if (!el.qualitySelect || !hls) return;
    if (el.qualitySelect.value === 'auto') {
      // keep auto selected
    }
  }

  function stopPlayback() {
    recordVodProgress('stop').catch(() => {});
    playbackRequestId++;
    try { if (window.desktopAPI && window.desktopAPI.setStreamHeaders) window.desktopAPI.setStreamHeaders({ rules: [] }).catch(() => {}); } catch (_) {}
    if (state.playing.activeEngine === 'libvlc' || activeLibVlcAttemptId) stopEmbeddedLibVlc();
    setActivePlaybackEngine('stopped');
    finishPlaybackAttempt('interrupted', state.lang === 'fa' ? 'پخش متوقف شد' : 'stopped by user');
    clearStartupWatchdog();
    destroyHls();
    try { el.video.pause(); } catch (_) {}
    el.video.removeAttribute('src');
    el.video.load();
    setStatus(t('stopped'));
    el.btnPlayPause.textContent = '▶';
    state.playStats = emptyPlayStats(state.playing.activeEngine);
    renderPlayStats();
    notifyPlaybackActive(isPlaybackActive());
    // keep selected channel but mark not playing
    // don't clear playing.channelKey so UI still shows what was selected
  }

  function toggleMute() {
    if (state.playing.activeEngine === 'libvlc') {
      libVlcMuted = !libVlcMuted;
      if (window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'set-mute', value: libVlcMuted, attemptId: activeLibVlcAttemptId }).catch(() => {});
      syncMuteButton();
      persist();
      return;
    }
    el.video.muted = !el.video.muted;
    syncMuteButton();
    persist();
  }

  function toggleFavoriteSelected() {
    const key = state.selectedChannelKey || state.playing.channelKey;
    if (key) toggleFavoriteByKey(key);
  }

  function togglePlayPause() {
    if (state.playing.activeEngine === 'libvlc') {
      if (window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'toggle', attemptId: activeLibVlcAttemptId }).catch(() => {});
      return;
    }
    if (!state.playing.channelKey) {
      // play selected or first
      const key = state.selectedChannelKey || (state.filteredChannels[0] && state.filteredChannels[0].key);
      if (key) playChannelByKey(key);
      return;
    }
    if (!hlsInstance && !el.video.getAttribute('src')) {
      // Stop and failed attempts release the media source, so play() alone does nothing.
      playChannelByKey(state.playing.channelKey);
      return;
    }
    if (el.video.paused) {
      const p = el.video.play();
      if (p && p.catch) p.catch(() => {});
    } else {
      el.video.pause();
    }
  }

  function playRelative(offset) {
    const list = state.filteredChannels;
    if (!list.length) return;
    let idx = findCurrentFilteredIndex();
    if (idx < 0) idx = 0;
    else idx = (idx + offset + list.length) % list.length;
    const ch = list[idx];
    if (ch) playChannelByKey(ch.key);
  }

  function retryOrNextMirror() {
    const ch = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
    if (!ch) return;
    // If not currently playing, just play.
    if (!state.playing.channelKey) { playChannelByKey(ch.key); return; }
    // If all mirrors failed, reset and retry from current
    if (state.playing.failedSources && state.playing.failedSources.size >= (ch.sources || []).length) {
      state.playing.failedSources = new Set();
      nativeFallbackSources = new Set();
      libVlcFallbackSources = new Set();
      const requestId = ++playbackRequestId;
      logEvent('info', 'Manual retry: reset failed mirrors for ' + (ch.name || ''));
      playCurrentSource(ch, { playbackRequestId: requestId });
      return;
    }
    // Try next mirror
    failoverToNextMirror(ch, 'manual');
  }

  // ---------------------------------------------------------------------------
  // Favorites / Recent
  // ---------------------------------------------------------------------------
  function toggleFavoriteByKey(key) {
    const ch = getChannelByKey(key);
    if (!ch) return;
    // A catch-up playback is tied to one past programme; it must not enter favorites.
    if (ch.isCatchup) { showToast(state.lang === 'fa' ? 'بازه‌های آرشیو به علاقه‌مندی‌ها اضافه نمی‌شوند.' : 'Archive windows cannot be favorited.', 'warn'); return; }
    if (state.favorites[key]) {
      delete state.favorites[key];
      showToast(t('favRemoved'));
    } else {
      state.favorites[key] = {
        key: ch.key,
        name: ch.name,
        tvgId: ch.tvgId || '',
        tvgName: ch.tvgName || '',
        originalTvgId: ch.originalTvgId || '',
        country: ch.country || '',
        language: ch.language || '',
        number: Number.isFinite(ch.number) ? ch.number : null,
        logoUrl: ch.logoUrl || '',
        group: ch.group || '',
        quality: ch.quality || '',
        packId: ch.packId || state.activePackId,
        sources: (ch.sources || []).slice(0, 8),
        ...xtreamMetadataForSavedChannel(ch),
        savedAt: Date.now(),
      };
      showToast(t('favAdded'), 'good');
    }
    persist();
    renderNav();
    // update visible favorite buttons
    if (state.nav === 'favorites') {
      refreshCurrentView();
    } else if (state.favoritesOnly) {
      applyFilter(); renderGroups(); renderChannelList();
    } else {
      // Update the specific item button and the now-playing fav button
      el.channelList.querySelectorAll(`[data-fav-key="${CSS.escape(key)}"]`).forEach(btn => {
        const isFav = !!state.favorites[key];
        btn.textContent = isFav ? '★' : '☆';
        btn.classList.toggle('fav-on', isFav);
        btn.classList.toggle('fav-off', !isFav);
      });
      if (state.playing.channelKey === key || state.selectedChannelKey === key) {
        const isFav = !!state.favorites[key];
        el.btnFavorite.textContent = isFav ? '★' : '☆';
        el.btnFavorite.style.color = isFav ? '#fbbf24' : '';
      }
    }
    renderSmartHome();
  }

  function recordLocalWatchHabit(channel) {
    if (!channel || !channel.key) return;
    const hour = String(new Date().getHours());
    const map = state.watchHabits || (state.watchHabits = {});
    const counts = map[channel.key] || (map[channel.key] = {});
    counts[hour] = Math.min(20, (Number(counts[hour]) || 0) + 1);
    const keys = Object.keys(map);
    if (keys.length > 80) delete map[keys[0]];
  }

  function pushRecent(channel) {
    if (!channel || !channel.key) return;
    // Catch-up windows are session-only; recents would keep a dead utc link.
    if (channel.isCatchup) return;
    const entry = {
      key: channel.key,
      name: channel.name,
      tvgId: channel.tvgId || '',
      tvgName: channel.tvgName || '',
      originalTvgId: channel.originalTvgId || '',
      country: channel.country || '',
      language: channel.language || '',
      number: Number.isFinite(channel.number) ? channel.number : null,
      logoUrl: channel.logoUrl || '',
      group: channel.group || '',
      quality: channel.quality || '',
      packId: channel.packId || state.activePackId,
      sources: (channel.sources || []).slice(0, 8),
      ...xtreamMetadataForSavedChannel(channel),
      watchedAt: Date.now(),
    };
    state.recent = [entry, ...state.recent.filter(r => r.key !== channel.key)].slice(0, 60);
  }

  // ---------------------------------------------------------------------------
  // Navigation / view
  // ---------------------------------------------------------------------------
  async function selectPack(packId) {
    state.nav = 'home';
    state.activePackId = packId;
    state.activeGroup = '__all__';
    state.search = '';
    el.searchInput.value = '';
    hideSettingsShowMain();
    renderNav();
    renderPacks();
    await loadAndShowActivePack();
    persist();
  }

  function restoreChannelSelection(pack) {
    const find = key => key && state.filteredChannels.find(ch => ch.key === key);
    const resumeKey = state.settings.resume && state.lastPlayed && state.lastPlayed.packId === pack.id && state.lastPlayed.channelKey;
    const target = find(state.selectedChannelKey) || find(state.playing.channelKey) || find(resumeKey) ||
      // Never label the player with another channel while something from a different list is playing.
      (isPlaybackActive() ? null : state.filteredChannels[0]);
    if (target) selectChannel(target.key, false);
  }

  // Favorites and recent channels keep their own copy of the links, and links expire. Renew the
  // copies whenever their playlist is loaded, or they keep playing dead links for ever.
  function refreshSavedChannels(packId, channels, complete) {
    const saved = [...Object.values(state.favorites || {}), ...(state.recent || [])].filter(item => item && item.key && item.packId === packId);
    if (!saved.length) return;
    const byKey = new Map(channels.map(channel => [channel.key, channel]));
    let changed = false;
    for (const item of saved) {
      const channel = byKey.get(item.key);
      if (!channel || !channel.sources || !channel.sources.length) continue;
      // The extra mirrors arrive later (or not at all); until then keep the saved ones behind the new main link.
      const known = new Set(channel.sources.map(source => source.url));
      const extra = complete ? [] : (item.sources || []).slice(1).filter(source => source && !known.has(source.url));
      const next = [...channel.sources, ...extra].slice(0, 8);
      const metadataChanged = applyXtreamMetadata(item, channel);
      if (!metadataChanged && JSON.stringify(next) === JSON.stringify(item.sources) && item.logoUrl === (channel.logoUrl || '')) continue;
      item.sources = next;
      item.logoUrl = channel.logoUrl || '';
      changed = true;
    }
    if (changed) persist();
  }

  async function loadAndShowActivePack(force = false) {
    const pack = getActivePack();
    const generation = ++state.packLoadGeneration;
    const keepCurrentList = state.nav === 'home' && state.loadedPackId === pack.id && state.channels.length > 0;
    el.pageTitle.textContent = packTitle(pack);
    el.pageSubtitle.textContent = packSubtitle(pack);
    state.loading = !keepCurrentList;
    state.refreshing = keepCurrentList;
    state.loadingError = null;
    if (!keepCurrentList) {
      state.lastLinkProbeDeadUrls = [];
      state.channels = [];
      state.filteredChannels = [];
      state.groups = [];
    }
    if (keepCurrentList && state.playlistSync) state.playlistSync = { ...state.playlistSync, refreshing: true };
    else state.playlistSync = { kind: 'refreshing', refreshing: false, packId: pack.id, attemptedAt: Date.now() };
    renderPlaylistSyncStatus();
    renderGroups();
    renderChannelList();

    // Refresh build metadata in the background; it does not replace the loaded catalog.
    refreshBuildMeta();

    let firstRenderComplete = false;
    let pendingEnrichedChannels = null;
    const applyEnrichedChannels = channels => {
      if (generation !== state.packLoadGeneration || state.nav !== 'home' || state.loadedPackId !== pack.id) return;
      state.channels = channels;
      state.groups = computeGroups(channels);
      refreshSavedChannels(pack.id, channels, state.playlistSync && state.playlistSync.kind === 'online');
      applyFilter();
      renderGroups();
      renderChannelList();
      renderPlaylistSyncStatus();
    };

    try {
      setStatus(keepCurrentList
        ? (state.lang === 'fa' ? 'در حال بررسی نسخهٔ تازه؛ فهرست فعلی حفظ شده است' : 'Checking for updates; keeping the current list')
        : t('loadingPlaylist'));
      const channels = await loadPack(pack, { force, generation, onEnrichment: enriched => {
        if (!firstRenderComplete) pendingEnrichedChannels = enriched;
        else applyEnrichedChannels(enriched);
      } });
      if (generation !== state.packLoadGeneration) return;
      // Prepare the replacement completely before swapping the visible catalog.
      const groups = computeGroups(channels);
      state.channels = channels;
      state.groups = groups;
      state.loadedPackId = pack.id;
      // A background refresh must not throw the viewer out of the group they are browsing.
      if (!keepCurrentList || !groups.includes(state.activeGroup)) state.activeGroup = '__all__';
      refreshSavedChannels(pack.id, channels, !(state.playlistSync && (state.playlistSync.mirrorsPending || state.playlistSync.kind === 'online-degraded')));
      state.epg.playlistUrl = (state.packCache.get(pack.id) || {}).epgUrl || '';
      ensureEpgForPlaylist();
      applyFilter();
      state.loading = false;
      state.refreshing = false;
      state.loadingError = null;
      if (state.playlistSync) state.playlistSync = { ...state.playlistSync, refreshing: false };
      renderPlaylistSyncStatus();
      renderGroups();
      renderChannelList();
      setStatus(t('ready'));
      updateSyncStatusLine();
      maybeShowPlaylistHealthReport();

      // Update selection metadata without restarting a stream already in progress.
      restoreChannelSelection(pack);
      firstRenderComplete = true;
      if (pendingEnrichedChannels) applyEnrichedChannels(pendingEnrichedChannels);
    } catch (err) {
      if (generation !== state.packLoadGeneration) return;
      console.error('Load pack failed', err);
      const safeError = summarizePlaylistLoadError(err);
      state.loading = false;
      state.refreshing = false;
      logEvent(keepCurrentList ? 'warn' : 'error', safeError);

      if (keepCurrentList) {
        state.loadingError = null;
        state.playlistSync = { ...(state.playlistSync || {}), kind: 'stale-current', refreshing: false, attemptedAt: Date.now(), error: safeError,
          diagnostics: compactRepositoryDiagnostics(err.repositoryDiagnostics || []) };
        renderPlaylistSyncStatus();
        renderGroups();
        renderChannelList();
        setStatus(t('ready'));
        showToast(safeError + (state.lang === 'fa' ? ' فهرست قبلی حفظ شد.' : ' The previous list was kept.'), 'warn');
        return;
      }

      state.loadingError = safeError;
      state.channels = [];
      state.filteredChannels = [];
      state.groups = [];
      renderGroups();
      renderChannelList();
      setStatus(t('error') + ': ' + safeError);

      // If startup loading failed, fall back to the last complete local bundle.
      const fallback = await loadCachedPackText(pack.id);
      if (generation !== state.packLoadGeneration) return;
      if (fallback) {
        try {
          countM3uEntries(fallback.text);
          state.epg.playlistUrl = '';
          const entries = await parseM3uAsync(fallback.text);
          const epgUrl = state.epg.playlistUrl;
          const parseCachedEntries = async text => {
            if (!text) return [];
            try { countM3uEntries(text); return await parseM3uAsync(text); } catch (_) { return []; }
          };
          const [alternatives, backups] = await Promise.all([
            parseCachedEntries(fallback.alternativesText), parseCachedEntries(fallback.backupText),
          ]);
          // Another playlist was opened while this one was being read.
          if (generation !== state.packLoadGeneration) return;
          if (entries.length > 0) {
            state.channels = buildChannelsWithMirrors(pack.id, entries, alternatives, backups);
            state.groups = computeGroups(state.channels);
            state.loadedPackId = pack.id;
            state.activeGroup = '__all__';
            applyFilter();
            state.loading = false;
            state.loadingError = null;
            const fileCount = [pack.path, pack.alternativesPath, pack.backupPath].filter(Boolean).length;
            const availableFiles = 1 + (alternatives.length ? 1 : 0) + (backups.length ? 1 : 0);
            const sync = {
              kind: 'local-cache', packId: pack.id, at: fallback.ts || 0,
              revision: fallback.revision || '', sourceHost: fallback.sourceHost || '',
              verifiedCount: Number.isInteger(fallback.verifiedCount) ? fallback.verifiedCount : (fallback.verified ? 1 : 0),
              fileCount: Number.isInteger(fallback.fileCount) ? fallback.fileCount : fileCount,
              availableFiles, error: safeError,
              diagnostics: compactRepositoryDiagnostics(err.repositoryDiagnostics || []),
            };
            state.playlistSync = sync;
            state.packCache.set(pack.id, { channels: state.channels, ts: Date.now(), sync, epgUrl });
            state.epg.playlistUrl = epgUrl;
            ensureEpgForPlaylist();
            renderPlaylistSyncStatus();
            renderGroups();
            renderChannelList();
            setStatus(t('ready') + (state.lang === 'fa' ? ' (کش محلی)' : ' (local cache)'));
            maybeShowPlaylistHealthReport();
            logEvent('warn', 'Loaded last-good playlist bundle from local cache: ' + pack.id);
            restoreChannelSelection(pack);
            return;
          }
        } catch (_) { /* invalid cache; keep the useful error state */ }
      }
      state.playlistSync = { kind: 'error', packId: pack.id, attemptedAt: Date.now(), error: safeError,
        verifiedCount: 0, fileCount: 0, diagnostics: compactRepositoryDiagnostics(err.repositoryDiagnostics || []) };
      renderPlaylistSyncStatus();
    }
  }

  function showFavorites() {
    state.packLoadGeneration++;
    state.loadedPackId = null;
    state.loading = false;
    state.refreshing = false;
    if (state.playlistSync) state.playlistSync = { ...state.playlistSync, refreshing: false };
    state.nav = 'favorites';
    state.activeGroup = '__all__';
    state.search = '';
    el.searchInput.value = '';
    hideSettingsShowMain();
    renderNav();
    renderPacks();
    el.pageTitle.textContent = t('favorites');
    el.pageSubtitle.textContent = t('officialRepo');

    const items = Object.values(state.favorites)
      .sort((a, b) => (Number(!!state.pinnedChannels[b.key]) - Number(!!state.pinnedChannels[a.key])) || ((b.savedAt || 0) - (a.savedAt || 0)))
      .map(f => ({
        key: f.key,
        packId: f.packId || '',
        name: f.name,
        group: f.group || t('favorites'),
        tvgId: f.tvgId || '',
        tvgName: f.tvgName || '',
        originalTvgId: f.originalTvgId || '',
        country: f.country || '',
        language: f.language || '',
        number: Number.isFinite(f.number) ? f.number : null,
        logoUrl: f.logoUrl || '',
        quality: f.quality || '',
        sources: f.sources || [],
      }));
    state.channels = items;
    state.groups = computeGroups(items);
    state.loading = false;
    state.loadingError = null;
    applyFilter();
    renderGroups();
    renderChannelList();
  }

  function showRecent() {
    state.packLoadGeneration++;
    state.loadedPackId = null;
    state.loading = false;
    state.refreshing = false;
    if (state.playlistSync) state.playlistSync = { ...state.playlistSync, refreshing: false };
    state.nav = 'recent';
    state.activeGroup = '__all__';
    state.search = '';
    el.searchInput.value = '';
    hideSettingsShowMain();
    renderNav();
    renderPacks();
    el.pageTitle.textContent = t('recent');
    el.pageSubtitle.textContent = t('officialRepo');

    const items = state.recent.map(r => ({
      key: r.key,
      packId: r.packId || '',
      name: r.name,
      group: r.group || t('recent'),
      tvgId: r.tvgId || '',
      tvgName: r.tvgName || '',
      originalTvgId: r.originalTvgId || '',
      country: r.country || '',
      language: r.language || '',
      number: Number.isFinite(r.number) ? r.number : null,
      logoUrl: r.logoUrl || '',
      quality: r.quality || '',
      sources: r.sources || [],
    }));
    state.channels = items;
    state.groups = computeGroups(items);
    state.loading = false;
    state.loadingError = null;
    applyFilter();
    renderGroups();
    renderChannelList();
  }

  function refreshCurrentView() {
    if (state.nav === 'favorites') { showFavorites(); return; }
    if (state.nav === 'recent') { showRecent(); return; }
    // home: re-apply filter/render on current channels
    applyFilter();
    renderGroups();
    renderChannelList();
  }

  // ---------------------------------------------------------------------------
  // Language
  // ---------------------------------------------------------------------------
  function applySettingsI18n() {
    const fa = state.lang === 'fa';
    const setText = (id, faText, enText) => { const n = document.getElementById(id); if (n) n.textContent = fa ? faText : enText; };
    const setOpt = (selId, value, faText, enText) => {
      const sel = document.getElementById(selId); if (!sel) return;
      const opt = Array.from(sel.options).find(o => o.value === value);
      if (opt) opt.textContent = fa ? faText : enText;
    };

    // settings card titles that lack data-i18n
    document.querySelectorAll('.settings-card-title').forEach(n => {
      const t0 = (n.textContent || '').trim();
      if (t0.includes('عیب‌یابی') || t0.toLowerCase().includes('diagnostic')) n.textContent = fa ? 'عیب‌یابی و گزارش (Diagnostics)' : 'Diagnostics & Logs';
      if (t0 === 'کانال‌های پنهان' || t0.toLowerCase() === 'hidden channels') n.textContent = fa ? 'کانال‌های پنهان' : 'Hidden Channels';
    });

    // setting labels/descs (by known IDs order)
    const labelMap = [
      ['settingTheme', 'تم', 'Theme', 'ظاهر کلی برنامه.', 'Overall app appearance.'],
      ['settingAccent', 'رنگ تأکیدی', 'Accent color', 'رنگ دکمه‌ها و هایلایت‌ها.', 'Buttons and highlight color.'],
      ['settingFontSize', 'اندازه فونت', 'Font size', 'برای خوانایی بهتر.', 'For better readability.'],
      ['settingCompact', 'حالت فشرده', 'Compact mode', 'فاصله‌ها کمتر، آیتم‌های بیشتر.', 'Tighter spacing, more items.'],
      ['settingBuffer', 'پروفایل بافر', 'Buffer profile', 'کم‌تأخیر بافر کوتاه‌تر دارد؛ پایدار بافر بزرگ‌تر و شروع کندتر. فقط HLS.js؛ پس از شروع پخش بعدی اعمال می‌شود.', 'Low latency keeps a shorter buffer; Stable uses a larger buffer and may start later. HLS.js only; applies on next playback.'],
      ['settingPlaybackEngine', 'موتور پخش', 'Playback engine', 'انتخاب موتور فقط هنگام شروع پخش اعمال می‌شود؛ در حالت خودکار بازیابی محدود و بدون probe پس‌زمینه فعال است.', 'Applied when playback starts; automatic mode uses bounded recovery and no background probes.'],
      ['settingAutoNextMirror', 'بازیابی هوشمند پخش', 'Smart playback recovery', 'پس از خطای مناسب HLS.js، همان منبع ابتدا با libVLC توکار (اگر runtime موجود باشد) و سپس حداکثر یک‌بار با پخش بومی امتحان می‌شود؛ بعد میرور بعدی. هیچ probe پس‌زمینه‌ای اجرا نمی‌شود.', 'On eligible HLS.js errors, retry the same source with embedded libVLC when its runtime is available, then native playback at most once; after that try the next mirror. No background probes are run.'],
      ['settingResume', 'ادامه آخرین کانال', 'Resume last channel', 'بعد از باز کردن برنامه، آخرین کانال انتخاب شود.', 'Select the last channel when app opens.'],
      ['settingLowData', 'حالت کم‌مصرف', 'Low-data mode', 'بارگذاری سبک‌تر و بافر محافظه‌کارانه.', 'Lighter loading and conservative buffer.'],
      ['settingAutoRefresh', 'بازخوانی خودکار پلی‌لیست', 'Auto-refresh playlist', 'پلی‌لیست فعال به‌صورت دوره‌ای تازه شود.', 'Periodically refresh the active playlist.'],
      ['settingShowHidden', 'نمایش کانال‌های پنهان', 'Show hidden channels', 'در صورت فعال بودن، کانال‌های مخفی هم نمایش داده می‌شوند.', 'When enabled, hidden channels are shown.'],
    ];
    // We set by walking .setting-row in order
    const rows = document.querySelectorAll('.settings-list .setting-row');
    // The rows are in order across the first two cards; easier map by index
    // card1: theme,accent,font,compact (4) card2: buffer,autofailover,resume,lowdata,autorefresh,showhidden (6)
    // but there are other rows (last sync row is different structure). We'll do best-effort by label matching.
    rows.forEach(row => {
      const label = row.querySelector('.setting-label');
      const desc = row.querySelector('.setting-desc');
      if (!label) return;
      const txt = label.textContent.trim();
      const control = row.querySelector('input,select');
      const controlId = control ? control.id : '';
      const match = labelMap.find(m => m[1] === txt || m[2] === txt || (controlId && m[0] === controlId));
      if (match) { label.textContent = fa ? match[1] : match[2]; if (desc) desc.textContent = fa ? match[3] : match[4]; }
    });

    // specific buttons/labels
    setText('btnApplySettings', 'اعمال تنظیمات', 'Apply settings');
    setText('btnShowPlaylistChanges', 'نمایش آخرین تغییرها', 'Show playlist changes');
    setOpt('playlistChangeFilter','all','همهٔ تغییرها','All changes');
    setOpt('playlistChangeFilter','added','افزوده‌شده‌ها','Added');
    setOpt('playlistChangeFilter','removed','حذف‌شده‌ها','Removed');
    setOpt('playlistChangeFilter','updated','به‌روزشده‌ها','Updated');
    setOpt('mirrorTrendPeriod','7','۷ روز اخیر','Last 7 days');
    setOpt('mirrorTrendPeriod','30','۳۰ روز اخیر','Last 30 days');
    setOpt('mirrorTrendPeriod','90','۹۰ روز اخیر','Last 90 days');
    setOpt('mirrorTrendPeriod','all','همهٔ داده‌های ذخیره‌شده','All saved data');
    // settings inspector nav labels
    const si = (key, faText, enText) => { document.querySelectorAll(`[data-i18n="${key}"]`).forEach(n => { n.textContent = fa ? faText : enText; }); };
    si('settingsGroupGeneral','عمومی','GENERAL');
    si('settingsGroupData','داده','DATA');
    si('settingsGroupSystem','سیستم','SYSTEM');
    si('appearanceDesc','تم، فونت، زبان','Theme, font, language');
    si('playbackDesc','بافر، failover، پخش','Buffer, failover, playback');
    si('syncDesc','رفرش، کش، متادیتا','Refresh, cache, metadata');
    si('sourcesBackup','منابع و بکاپ','Sources & backup');
    si('sourcesDesc','M3U، JSON، پنهان‌ها','M3U, JSON, hidden');
    si('updateDesc','نسخه و دانلود','Version & download');
    si('diagnostics','عیب‌یابی','Diagnostics');
    si('diagnosticsDesc','لاگ و گزارش','Logs & report');
    si('aboutDesc','اطلاعات برنامه','App info');
    si('appearancePanelSub','ظاهر برنامه را شخصی‌سازی کنید.','Customize the app appearance.');
    si('playbackPanelSub','تنظیمات پخش، بافر و رفتار خطا.','Playback, buffer, and error-handling settings.');
    si('syncPanelSub','رفرش خودکار، کش و وضعیت همگام‌سازی.','Auto-refresh, cache, and sync status.');
    si('sourcesPanelSub','منابع M3U سفارشی، بکاپ JSON و کانال‌های پنهان.','Custom M3U sources, JSON backup, and hidden channels.');
    si('updatePanelSub','نسخهٔ فعلی را بررسی کنید و نسخهٔ جدید را دانلود کنید.','Check the current version and download updates.');
    si('preview','پیش‌نمایش','Preview');
    si('previewHint','تغییرات تم/فونت/اکسنت را اعمال کنید تا روی کل برنامه اثر بگذارد.','Apply theme/font/accent changes to affect the whole app.');
    const st = document.querySelector('[data-i18n="settingsTitle"]'); if (st) st.textContent = fa ? 'تنظیمات' : 'Settings';
    const ss = document.querySelector('[data-i18n="settingsSub"]'); if (ss) ss.textContent = fa ? 'تغییرات را بررسی کنید و با دکمهٔ اعمال ذخیره/اعمال کنید.' : 'Review changes and click Apply to save them.';
    setText('btnSyncNow', 'همگام‌سازی اکنون', 'Sync now');
    setText('btnRefreshEpg', 'بروزرسانی EPG', 'Refresh EPG');
    setText('btnClearCache', 'پاک کردن کش', 'Clear cache');
    setText('btnExportData', 'خروجی تنظیمات/داده', 'Export settings/data');
    setText('btnExportFavoritesM3u', 'خروجی علاقه‌مندی‌ها M3U', 'Export favorites as M3U');
    setText('btnExportFavoritesShared', 'خروجی علاقه‌مندی‌ها JSON (اندروید)', 'Export favorites JSON (Android)');
    setText('btnImportData', 'ورود فایل پشتیبان', 'Import backup');
    setText('btnCheckUpdate', 'بررسی آپدیت', 'Check for update');
    setText('btnOpenUpdate', 'باز کردن صفحه دانلود/آپدیت', 'Open download/update page');
    setText('btnHideChannel', '🙈 مخفی کردن', '🙈 Hide');
    setText('btnPinChannel', '📌 پین', '📌 Pin');
    setText('btnUnhideAll', 'نمایش همه کانال‌های پنهان‌شده', 'Unhide all channels');
    setText('btnClearRecent', 'پاک کردن اخیر', 'Clear recent');
    setText('btnClearFavorites', 'پاک کردن علاقه‌مندی‌ها', 'Clear favorites');
    setText('btnCopyDiag', 'کپی گزارش عیب‌یابی', 'Copy diagnostics');
    setText('btnClearDiag', 'پاک کردن لاگ', 'Clear log');
    setText('btnHealthCheck', 'تست سلامت لینک‌ها', 'Health check links');
    setText('btnOpenVlc', 'باز کردن در VLC', 'Open in VLC');

    // Select options
    setOpt('settingTheme','dark','تیره (Glass Aurora)','Dark (Glass Aurora)');
    setOpt('settingTheme','midnight','نیمه‌شب','Midnight');
    setOpt('settingTheme','ocean','اقیانوسی','Ocean');
    setOpt('settingTheme','emerald','زمردی','Emerald');
    setOpt('settingTheme','light','روشن','Light');
    setOpt('settingTheme','amoled','سیاه کامل (AMOLED)','AMOLED Black');
    setOpt('settingAccent','cyan','فیروزه‌ای','Cyan');
    setOpt('settingAccent','violet','بنفش','Violet');
    setOpt('settingAccent','blue','آبی','Blue');
    setOpt('settingAccent','green','سبز','Green');
    setOpt('settingAccent','amber','کهربایی','Amber');
    setOpt('settingAccent','rose','صورتی','Rose');
    setOpt('settingAccent','red','قرمز','Red');
    setOpt('settingFontSize','12','12 (ریز)','12 (Small)');
    setOpt('settingFontSize','13','13','13');
    setOpt('settingFontSize','14','14','14');
    setOpt('settingFontSize','15','15 (پیش‌فرض)','15 (Default)');
    setOpt('settingFontSize','16','16','16');
    setOpt('settingFontSize','17','17','17');
    setOpt('settingFontSize','18','18','18');
    setOpt('settingFontSize','20','20 (بزرگ)','20 (Large)');
    setOpt('settingFontSize','22','22 (خیلی بزرگ)','22 (XL)');
    // Explicit playback engine preference; unavailable libVLC safely resolves to browser playback.
    setOpt('settingPlaybackEngine','auto','خودکار (پیشنهادی)','Automatic (recommended)');
    setOpt('settingPlaybackEngine','libvlc','libVLC توکار (در صورت نصب)','Embedded libVLC (when available)');
    setOpt('settingPlaybackEngine','browser','مرورگر (HLS.js / HTML5)','Browser (HLS.js / HTML5)');
    // buffer profile (support both old and new values)
    setOpt('settingBuffer','low','کم‌تأخیر (بافر کوتاه‌تر)','Low latency (shorter buffer)');
    setOpt('settingBuffer','medium','متعادل (پیش‌فرض)','Balanced (default)');
    setOpt('settingBuffer','high','پایدار (بافر بزرگ‌تر)','Stable (larger buffer)');
    setOpt('settingAutoRefresh','0','خاموش','Off');
    setOpt('settingAutoRefresh','6','هر ۶ ساعت','Every 6 hours');
    setOpt('settingAutoRefresh','12','هر ۱۲ ساعت','Every 12 hours');
    setOpt('settingAutoRefresh','24','هر ۲۴ ساعت','Every 24 hours');
    setOpt('sortSelect','default','مرتب‌سازی: پیش‌فرض','Sort: Default');
    setOpt('sortSelect','name','نام (A-Z)','Name (A-Z)');
    setOpt('sortSelect','group','گروه','Group');
    setOpt('sortSelect','quality','کیفیت','Quality');
    setOpt('qualitySelect','auto','Auto quality','Auto quality');
    setOpt('epgGuideScope','filtered',t('epgGuideScopeFiltered'),t('epgGuideScopeFiltered'));
    setOpt('epgGuideScope','selected',t('epgGuideScopeSelected'),t('epgGuideScopeSelected'));

    // Static labels in settings cards (last sync row)
    document.querySelectorAll('.setting-label').forEach(n => {
      const t0 = n.textContent.trim();
      if (t0 === 'آخرین همگام/بیلد' || t0 === 'Last sync/build') n.textContent = fa ? 'آخرین همگام/بیلد' : 'Last sync/build';
      if (t0 === 'نسخه اپ' || t0 === 'App version') n.textContent = fa ? 'نسخه اپ' : 'App version';
      if (t0 === 'آخرین نسخه موجود' || t0 === 'Latest available') n.textContent = fa ? 'آخرین نسخه موجود' : 'Latest available';
      if (t0 === 'وضعیت' || t0 === 'Status') n.textContent = fa ? 'وضعیت' : 'Status';
    });
    // about rows
    const aboutRows = document.querySelectorAll('.about-row');
    const aboutPairs = [
      ['نسخه دسکتاپ ویندوز (Electron) — نصب‌شونده با Setup EXE.', 'Windows desktop version (Electron) — installable via Setup EXE.'],
      ['طراحی رابط: Glass Aurora (نمونه ۳) با آیکن رسمی پروژه.', 'UI design: Glass Aurora (Sample 3) with official project icon.'],
      ['منبع داده: مخزن 4kings6114/IPTV (GitHub Pages + Raw) با لینک‌های جایگزین.', 'Data source: 4kings6114/IPTV repository (GitHub Pages + Raw) with mirror links.'],
    ];
    aboutRows.forEach((n,i)=>{ if(aboutPairs[i]) n.textContent = fa ? aboutPairs[i][0] : aboutPairs[i][1]; });

    // desc for last sync
    document.querySelectorAll('.setting-desc').forEach(n => {
      const t0 = n.textContent.trim();
      if (t0.includes('زمان آخرین build') || t0.includes('Last playlist build time')) n.textContent = fa ? 'زمان آخرین build پلی‌لیست از publication/build_summary.' : 'Last playlist build time from publication/build_summary.';
      if (t0.includes('نسخه فعلی نصب') || t0.includes('Currently installed')) n.textContent = fa ? 'نسخه فعلی نصب‌شده.' : 'Currently installed version.';
      if (t0.includes('آخرین انتشار دسکتاپ') || t0.includes('Latest desktop release')) n.textContent = fa ? 'آخرین انتشار دسکتاپ در GitHub Releases.' : 'Latest desktop release on GitHub Releases.';
    });
  }

  function applyLanguage() {
    const lang = state.lang;
    const isFa = lang === 'fa';
    el.html.lang = isFa ? 'fa' : 'en';
    el.html.dir = isFa ? 'rtl' : 'ltr';
    el.html.setAttribute('data-lang', lang);

    // Static i18n nodes
    document.querySelectorAll('[data-i18n]').forEach(node => {
      const key = node.getAttribute('data-i18n');
      if (key) node.textContent = t(key);
    });

    el.langLabel.textContent = isFa ? 'EN' : 'FA';
    el.searchInput.placeholder = t('searchPlaceholder');
    if (el.epgGuideSearch) el.epgGuideSearch.placeholder = t('epgSearchPlaceholder');
    updateNotificationPermissionUi();
    el.brandSub.textContent = t('desktopPlayer');
    el.aboutText.textContent = t('aboutText');
    el.btnCopyLink.textContent = t('copyLink');
    el.btnOpenExternal.textContent = t('openInBrowser');
    el.urlModalTitle.textContent = t('addM3uTitle');
    el.urlModalSub.textContent = t('addM3uSub');
    el.urlModalNameLabel.textContent = t('nameOptional');
    el.urlModalUrlLabel.textContent = t('playlistUrl');
    el.urlModalCancel.textContent = t('cancel');
    el.urlModalOk.textContent = t('add');
    el.xtreamModalTitle.textContent = t('xtreamTitle');
    el.xtreamModalSub.textContent = t('xtreamSub');
    el.xtreamModalServerLabel.textContent = t('xtreamServer');
    el.xtreamModalUserLabel.textContent = t('xtreamUsername');
    el.xtreamModalPassLabel.textContent = t('xtreamPassword');
    el.xtreamModalNameLabel.textContent = t('xtreamNameOptional');
    el.xtreamModalCancel.textContent = t('cancel');
    el.xtreamModalOk.textContent = t('add');
    el.vodModalTitle.textContent = t('vodTitle');
    el.vodCloseModal.textContent = t('vodClose');
    el.vodSearch.placeholder = t('searchPlaceholder');
    el.globalSearchTitle.textContent = '🔍 ' + t('globalSearchTitle');
    el.globalSearchClose.textContent = t('globalSearchClose');
    el.globalSearchInput.placeholder = t('searchPlaceholder');
    el.globalSearchEmpty.textContent = t('globalSearchHint');
    updateRecordingUi();
    if (el.globalSearchModal && el.globalSearchModal.classList.contains('show')) renderGlobalSearch();
    el.overlayTitle.textContent = t('selectChannel');
    el.overlaySub.textContent = t('selectChannelSub');

    // Desktop-feasible network note
    const dn = document.getElementById('desktopNetworkNote');
    if (dn) dn.textContent = isFa
      ? 'نکته دسکتاپ: اولویت Wi-Fi/DSCP در ویندوز به سطح سیستم/درایور بستگی دارد؛ این برنامه معادل‌های قابل اجرا (محدودسازی دانلود پس‌زمینه، جلوگیری از تعلیق هنگام پخش، DNS IPv4، انتخاب سریع‌ترین میرور و بافر تایم‌شیفت) را اعمال می‌کند.'
      : 'Desktop note: Wi-Fi/DSCP priority depends on OS/driver support. The app applies desktop-feasible equivalents (pause background downloads during playback, prevent app suspension while playing, prefer IPv4 DNS, fastest-mirror QoS, and Timeshift buffer).';
    try { syncAudioOnlyOverlay(); } catch(_) {}
    try { const _ch = getChannelByKey(state.playing.channelKey || state.selectedChannelKey); updateFeaturedHero(_ch); } catch(_) {}

    // Update dynamic bits
    renderPacks();
    renderNav();
    updateXtreamVodButton();
    renderXtreamAccountsList();
    if (el.vodModal && el.vodModal.classList.contains('show')) renderXtreamVodPanel();
    renderGroups();
    // Refresh count label with proper locale
    el.channelCount.textContent = `${state.filteredChannels.length.toLocaleString(isFa ? 'fa-IR' : 'en-US')} ${t('channelWord')}`;
    applySettingsI18n();
    // Update now playing area labels
    if (!state.playing.channelKey) {
      el.nowName.textContent = t('notPlayedYet');
    } else {
      const ch = getChannelByKey(state.playing.channelKey);
      if (ch) updateNowPlayingUI(ch, ch.sources[state.playing.sourceIndex] || ch.sources[0], state.playing.sourceIndex);
    }
    // Update the page title if showing a pack
    if (state.nav === 'home') {
      const pack = getActivePack();
      el.pageTitle.textContent = packTitle(pack);
      el.pageSubtitle.textContent = packSubtitle(pack);
    } else if (state.nav === 'favorites') {
      el.pageTitle.textContent = t('favorites');
      el.pageSubtitle.textContent = t('officialRepo');
    } else if (state.nav === 'recent') {
      el.pageTitle.textContent = t('recent');
      el.pageSubtitle.textContent = t('officialRepo');
    } else if (state.nav === 'settings') {
      el.pageTitle.textContent = t('settings');
      el.pageSubtitle.textContent = t('officialRepo');
      renderSettings();
    }
    // Reload active pack labels inside list? source labels change language; re-render list is cheap enough
    // but don't refetch. Just rerender.
    renderChannelList();
    setActivePlaybackEngine(state.playing.activeEngine || '');
  }

  function toggleLanguage() {
    state.lang = state.lang === 'fa' ? 'en' : 'fa';
    persist();
    applyLanguage();
  }

  // ---------------------------------------------------------------------------
  // Xtream (Xtream Codes API): accounts, pack loading, VOD panel, resume
  // All network calls go through the bounded main-process fetcher (fetchRemoteText)
  // because panel servers do not send CORS headers. Pure logic lives in xtream.js.
  // ---------------------------------------------------------------------------
  const XTREAM_CATALOG_MAX_AGE_MS = 6 * 60 * 60 * 1000;
  const XTREAM_SERIES_INFO_TTL_MS = 30 * 60 * 1000;
  const XTREAM_VOD_PAGE_SIZE = 120;
  let xtreamModalBusy = false;
  const xtreamVodChannelIndex = new Map(); // session-only: key -> channel for VOD items
  let vodUi = { tab: 'movies', search: '', categoryId: '__all__', page: 1, accountId: '', loading: false, seriesId: null, detailLoading: false };

  function xtreamPolicy() { return window.XtreamPolicy || null; }
  function xtreamAccountFallbackTitle(server) {
    const P = xtreamPolicy();
    return (P && P.serverHost(server)) || 'Xtream';
  }
  function xtreamPackSubtitle(acc) {
    const host = (xtreamPolicy() && xtreamPolicy().serverHost(acc.server)) || acc.server || '';
    const counts = acc.counts && typeof acc.counts === 'object' ? acc.counts : null;
    if (!counts || (!counts.live && !counts.movies && !counts.series)) return host;
    const fa = state.lang === 'fa';
    const fmt = n => Number(n || 0).toLocaleString(fa ? 'fa-IR' : 'en-US');
    return `${host}${counts.live ? ` · ${fmt(counts.live)} ${fa ? 'کانال' : 'live'}` : ''}` +
      `${counts.movies ? ` · ${fmt(counts.movies)} ${fa ? 'فیلم' : 'movies'}` : ''}` +
      `${counts.series ? ` · ${fmt(counts.series)} ${fa ? 'سریال' : 'series'}` : ''}`;
  }
  function getXtreamAccount(accountId) {
    return (state.xtreamAccounts || []).find(acc => acc.id === accountId) || null;
  }
  function xtreamErrorText(error) {
    const fa = state.lang === 'fa';
    const kind = String(error && error.xtreamKind || '');
    if (kind === 'auth') return fa
      ? 'سرور پاسخ داد، ولی نام کاربری یا رمز عبور درست نیست یا اشتراک منقضی شده است.'
      : 'The server answered, but the username or password is wrong, or the subscription expired.';
    if (kind === 'timeout') return fa
      ? 'سرور دیر پاسخ داد؛ بعداً دوباره تلاش کنید یا آدرس را بررسی کنید.'
      : 'The server took too long to answer; try again later or check the address.';
    if (kind === 'too-large') return fa
      ? 'پاسخ سرور بیش‌ازحد بزرگ بود و دریافت متوقف شد.'
      : 'The server response was too large and was stopped.';
    if (kind === 'http') return fa
      ? `سرور خطای HTTP ${Number(error && error.xtreamStatus) || ''} برگرداند.`
      : `The server answered with HTTP ${Number(error && error.xtreamStatus) || ''}.`;
    if (kind === 'invalid') return fa
      ? 'پاسخ سرور قابل خواندن نبود؛ این آدرس احتمالاً یک سرور Xtream نیست.'
      : 'The answer could not be read; this address is probably not an Xtream server.';
    return fa
      ? 'اتصال به سرور برقرار نشد؛ آدرس، اینترنت یا پروکسی را بررسی کنید.'
      : 'Could not reach the server; check the address, your connection or proxy.';
  }

  async function xtreamFetchJson(url, timeoutMs = 30000) {
    const P = xtreamPolicy();
    let result = null;
    if (window.desktopAPI && typeof window.desktopAPI.fetchRemoteText === 'function') {
      result = await window.desktopAPI.fetchRemoteText({ url, timeoutMs, maxBytes: 64 * 1024 * 1024 });
    } else {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), timeoutMs);
      try {
        const res = await fetch(url, { signal: ctrl.signal, cache: 'no-store', redirect: 'follow' });
        if (!res.ok) result = { ok: false, kind: 'http', statusCode: res.status };
        else result = { ok: true, text: await res.text(), statusCode: res.status };
      } catch (error) {
        result = { ok: false, kind: String(error && error.name) === 'AbortError' ? 'timeout' : 'network' };
      } finally { clearTimeout(timer); }
    }
    if (!result || !result.ok) {
      const error = new Error('Xtream request failed: ' + (result && result.kind || 'network'));
      error.xtreamKind = (result && result.kind) || 'network';
      error.xtreamStatus = (result && result.statusCode) || 0;
      throw error;
    }
    const parsed = P ? P.parseJsonResponse(result.text) : { ok: false, kind: 'invalid' };
    if (!parsed.ok) {
      const error = new Error('Xtream response was not valid JSON');
      error.xtreamKind = parsed.kind === 'not-json' ? 'invalid' : 'invalid';
      error.responseText = String(result.text || '').slice(0, 200);
      throw error;
    }
    return parsed.value;
  }

  function xtreamNormalizeCategories(list) {
    const P = xtreamPolicy();
    const map = P ? P.categoryMap(list) : new Map();
    return [...map.entries()].map(([id, name]) => ({ id, name })).sort((a, b) => a.name.localeCompare(b.name, 'fa'));
  }

  // player_api.php without an action is the cheapest "do these credentials work" probe.
  async function xtreamCheckAccount(server, username, password) {
    const P = xtreamPolicy();
    const value = await xtreamFetchJson(P.buildPlayerApiUrl(server, username, password, {}), 20000);
    const check = P.classifyAuthResponse(value, '');
    if (!check.ok) {
      const error = new Error('Xtream credentials rejected');
      error.xtreamKind = check.kind;
      throw error;
    }
    return value;
  }

  async function fetchXtreamCatalog(acc) {
    const P = xtreamPolicy();
    const build = action => P.buildPlayerApiUrl(acc.server, acc.username, acc.password, action ? { action } : {});
    await xtreamCheckAccount(acc.server, acc.username, acc.password);
    // One dead endpoint (some panels ship no VOD at all) must not kill the whole sync.
    const safe = async (action, timeoutMs) => {
      try { return await xtreamFetchJson(build(action), timeoutMs); }
      catch (error) { logEvent('warn', `Xtream ${action} failed: ${error.xtreamKind || 'network'}`); return null; }
    };
    const [liveCats, liveStreams, vodCats, vodStreams, seriesCats, seriesList] = await Promise.all([
      safe('get_live_categories', 30000),
      safe('get_live_streams', 60000),
      safe('get_vod_categories', 30000),
      safe('get_vod_streams', 60000),
      safe('get_series_categories', 30000),
      safe('get_series', 60000),
    ]);
    if (!Array.isArray(liveStreams) || liveStreams.length === 0) {
      const error = new Error('Xtream live list is empty');
      error.xtreamKind = 'auth';
      throw error;
    }
    const live = P.normalizeLiveCatalog(liveCats, liveStreams);
    const movies = P.normalizeVodCatalog(vodCats, vodStreams);
    const series = P.normalizeSeriesCatalog(seriesCats, seriesList);
    return {
      ts: Date.now(),
      live: live.channels,
      movies: movies.movies,
      series: series.series,
      cats: {
        live: xtreamNormalizeCategories(liveCats),
        vod: xtreamNormalizeCategories(vodCats),
        series: xtreamNormalizeCategories(seriesCats),
      },
    };
  }

  function xtreamCatalogCacheKey(accountId) { return 'xtream-catalog:' + String(accountId || ''); }

  async function saveXtreamCatalogCache(accountId, catalog) {
    try {
      const json = JSON.stringify(catalog);
      if (!json || json.length > 7.5 * 1024 * 1024) return false;
      const db = await openPlaylistCacheDb();
      if (!db) return false;
      const saved = await new Promise(resolve => {
        try {
          const tx = db.transaction('packs', 'readwrite');
          tx.objectStore('packs').put({ ts: Date.now(), catalogJson: json }, xtreamCatalogCacheKey(accountId));
          tx.oncomplete = () => resolve(true);
          tx.onerror = tx.onabort = () => resolve(false);
        } catch (_) { resolve(false); }
      });
      db.close();
      return saved;
    } catch (_) { return false; }
  }

  async function loadXtreamCatalogCache(accountId) {
    try {
      const db = await openPlaylistCacheDb();
      if (!db) return null;
      const record = await new Promise(resolve => {
        try {
          const request = db.transaction('packs', 'readonly').objectStore('packs').get(xtreamCatalogCacheKey(accountId));
          request.onsuccess = () => resolve(request.result || null);
          request.onerror = () => resolve(null);
        } catch (_) { resolve(null); }
      });
      db.close();
      if (record && typeof record.catalogJson === 'string') {
        const catalog = JSON.parse(record.catalogJson);
        if (catalog && typeof catalog === 'object' && Array.isArray(catalog.live)) {
          return { ts: Number(record.ts) || 0, catalog };
        }
      }
    } catch (_) { /* cache miss */ }
    return null;
  }

  async function clearXtreamCatalogCache(accountId) {
    try {
      const db = await openPlaylistCacheDb();
      if (!db) return;
      await new Promise(resolve => {
        try {
          const tx = db.transaction('packs', 'readwrite');
          tx.objectStore('packs').delete(xtreamCatalogCacheKey(accountId));
          tx.oncomplete = tx.onerror = tx.onabort = () => resolve();
        } catch (_) { resolve(); }
      });
      db.close();
    } catch (_) { /* best effort */ }
  }

  function buildXtreamLiveChannels(pack, acc, catalog) {
    const P = xtreamPolicy();
    const channels = [];
    for (const item of catalog.live) {
      const urls = P.buildLiveUrls(acc.server, acc.username, acc.password, item.streamId, '');
      if (!urls.length) continue;
      channels.push({
        key: `xtv:${acc.id}:${item.streamId}`,
        packId: pack.id,
        number: item.number,
        name: item.name,
        group: item.category,
        tvgId: item.epgId || '',
        tvgName: '',
        originalTvgId: '',
        logoUrl: item.icon,
        country: '',
        language: '',
        quality: detectQuality('', item.name),
        sources: urls.map((url, index) => ({
          url,
          label: index === 0 ? (state.lang === 'fa' ? 'اصلی · Primary' : 'Primary') : (state.lang === 'fa' ? `جایگزین #${index + 1}` : `Alt #${index + 1}`),
          quality: '', userAgent: '', referer: '', origin: '', isBackup: false,
        })),
        sortOrder: channels.length,
        isXtream: true,
        xtreamStreamId: item.streamId,
        xtreamArchive: !!item.archive,
        xtreamArchiveDuration: Number(item.archiveDuration) || 0,
      });
    }
    return channels;
  }

  async function loadXtreamPack(pack) {
    const P = xtreamPolicy();
    const acc = getXtreamAccount(pack._xtream);
    if (!acc || !P) throw new Error('Xtream account not found');
    const generation = state.packLoadGeneration;
    const onActivePack = () => state.activePackId === pack.id && generation === state.packLoadGeneration;

    const cached = await loadXtreamCatalogCache(acc.id);
    let catalog = cached && cached.catalog && Array.isArray(cached.catalog.live) ? cached.catalog : null;
    const fresh = !!catalog && (Date.now() - (cached.ts || 0)) < XTREAM_CATALOG_MAX_AGE_MS;

    if (!fresh) {
      try {
        setStatus(state.lang === 'fa' ? 'در حال دریافت فهرست از سرور Xtream…' : 'Fetching the list from the Xtream server…');
        catalog = await fetchXtreamCatalog(acc);
        await saveXtreamCatalogCache(acc.id, catalog);
        acc.lastSyncAt = Date.now();
        acc.counts = { live: catalog.live.length, movies: catalog.movies.length, series: catalog.series.length };
        persist();
        const text = P.liveCatalogToM3u(catalog.live, acc.server, acc.username, acc.password);
        const previousCache = await loadCachedPackText(pack.id);
        await saveCachedPackText(pack.id, text);
        if (previousCache && previousCache.text) announcePlaylistChanges(await comparePlaylistText(previousCache.text, text));
        if (onActivePack()) {
          state.playlistSync = { kind: 'xtream', packId: pack.id, at: Date.now(), verifiedCount: 0, fileCount: 1 };
          renderPlaylistSyncStatus();
        }
        logEvent('good', `Xtream sync: ${catalog.live.length} live, ${catalog.movies.length} movies, ${catalog.series.length} series`);
      } catch (error) {
        if (!catalog) {
          error.xtreamKind = error.xtreamKind || 'network';
          if (onActivePack()) {
            state.playlistSync = { kind: 'error', packId: pack.id, at: Date.now(), verifiedCount: 0, fileCount: 1, error: xtreamErrorText(error) };
            renderPlaylistSyncStatus();
          }
          throw error;
        }
        logEvent('warn', 'Xtream refresh failed; showing the saved list (' + (error.xtreamKind || 'network') + ')');
        if (onActivePack()) {
          state.playlistSync = { kind: 'xtream-offline', packId: pack.id, at: cached.ts || Date.now(), verifiedCount: 0, fileCount: 1 };
          renderPlaylistSyncStatus();
        }
      }
    } else if (onActivePack()) {
      state.playlistSync = { kind: 'xtream-cache', packId: pack.id, at: cached.ts || 0, verifiedCount: 0, fileCount: 1 };
      renderPlaylistSyncStatus();
    }

    state.xtreamCatalogByAccount.set(acc.id, catalog);
    // The guide follows the account; loadPack copies this into the pack cache entry.
    if (generation === state.packLoadGeneration) state.epg.playlistUrl = P.buildXmltvUrl(acc.server, acc.username, acc.password) || '';
    const channels = buildXtreamLiveChannels(pack, acc, catalog);
    if (channels.length === 0) throw new Error('Empty playlist');
    return channels;
  }

  // --- VOD channels ---------------------------------------------------------

  function isXtreamVodKey(key) {
    return typeof key === 'string' && key.startsWith('xtvod:');
  }

  function buildXtreamMovieChannel(acc, movie) {
    const P = xtreamPolicy();
    if (!acc || !movie || !P) return null;
    const url = P.buildMovieUrl(acc.server, acc.username, acc.password, movie.streamId, movie.extension);
    if (!url) return null;
    return {
      key: P.vodChannelKey(acc.id, 'movie', movie.streamId),
      packId: acc.id,
      name: movie.name,
      group: '🎬 ' + (state.lang === 'fa' ? 'فیلم‌ها' : 'Movies'),
      tvgId: '', tvgName: '', originalTvgId: '',
      logoUrl: movie.poster || '',
      country: '', language: '',
      quality: detectQuality('', movie.name),
      sources: [{ url, label: 'Xtream', quality: '', userAgent: '', referer: '', origin: '', isBackup: false }],
      isVod: true,
      vodKind: 'movie',
      vodCategory: movie.category || '',
    };
  }

  function buildXtreamEpisodeChannel(acc, series, episode) {
    const P = xtreamPolicy();
    if (!acc || !series || !episode || !P) return null;
    const url = P.buildEpisodeUrl(acc.server, acc.username, acc.password, episode.id, episode.extension);
    if (!url) return null;
    const title = episode.title && episode.title !== 'EP ' + episode.number ? ` · ${episode.title}` : '';
    return {
      key: P.vodChannelKey(acc.id, 'series', episode.id),
      packId: acc.id,
      name: `${series.name} — S${episode.season}·E${episode.number}${title}`.slice(0, 200),
      group: '📺 ' + (state.lang === 'fa' ? 'سریال‌ها' : 'Series'),
      tvgId: '', tvgName: '', originalTvgId: '',
      logoUrl: series.poster || episode.still || '',
      country: '', language: '',
      quality: '',
      sources: [{ url, label: 'Xtream', quality: '', userAgent: '', referer: '', origin: '', isBackup: false }],
      isVod: true,
      vodKind: 'series',
      vodCategory: series.category || '',
    };
  }

  function getXtreamVodChannelByKey(key) {
    // The same session index also owns synthetic catch-up channels. Resolve it
    // before the VOD-key guard: catch-up keys deliberately use a different prefix.
    const indexed = xtreamVodChannelIndex.get(key);
    if (indexed) return indexed;
    const P = xtreamPolicy();
    if (!P || !isXtreamVodKey(key)) return null;
    // A saved progress record keeps «ادامهٔ تماشا» and recents working even
    // before (or without) the catalog being loaded in this session.
    const saved = state.xtreamProgress[key];
    if (saved && saved.url) {
      return {
        key,
        packId: '',
        name: saved.name || 'VOD',
        group: saved.group || '',
        tvgId: '', tvgName: '', originalTvgId: '',
        logoUrl: saved.logoUrl || '',
        country: '', language: '', quality: '',
        sources: [{ url: saved.url, label: 'Xtream', quality: '', userAgent: '', referer: '', origin: '', isBackup: false }],
        isVod: true,
      };
    }
    const parsed = P.parseVodChannelKey(key);
    if (!parsed) return null;
    const acc = getXtreamAccount(parsed.accountId);
    const catalog = acc && state.xtreamCatalogByAccount.get(acc.id);
    if (acc && catalog && parsed.kind === 'movie') {
      const movie = catalog.movies.find(item => item.streamId === parsed.itemId);
      if (movie) {
        const channel = buildXtreamMovieChannel(acc, movie);
        if (channel) xtreamVodChannelIndex.set(key, channel);
        return channel;
      }
    }
    return null;
  }

  function playXtreamVodChannel(channel) {
    if (!channel) return;
    if (state.settings.kidsMode) {
      showToast(state.lang === 'fa' ? 'حالت کودک فعال است؛ فیلم و سریال در دسترس نیست.' : 'Kids mode is on; movies and series are unavailable.', 'warn');
      return;
    }
    if (refuseIfLocked(channel)) return;
    xtreamVodChannelIndex.set(channel.key, channel);
    playChannelByKey(channel.key);
  }

  // --- Resume («ادامهٔ تماشا») -----------------------------------------------

  function prepareVodResume(channel) {
    state.vodResumePending = null;
    if (!channel || !isXtreamVodKey(channel.key)) return;
    const saved = state.xtreamProgress[channel.key];
    if (!saved) return;
    const pos = Number(saved.pos) || 0;
    const dur = Number(saved.dur) || 0;
    if (pos <= 15) return;
    if (dur > 0 && pos >= dur * 0.97) return; // already watched to the end
    state.vodResumePending = { key: channel.key, pos: Math.max(0, pos - 3), tries: 0, applied: false };
  }

  function formatVodMinutes(seconds) {
    const minutes = Math.max(0, Math.round((Number(seconds) || 0) / 60));
    return state.lang === 'fa' ? `${minutes.toLocaleString('fa-IR')} دقیقه` : `${minutes} min`;
  }

  function applyVodResumeIfPending() {
    const pending = state.vodResumePending;
    if (!pending || pending.applied) return;
    if (state.playing.channelKey !== pending.key) { state.vodResumePending = null; return; }
    pending.tries += 1;
    if (pending.tries > 60) { state.vodResumePending = null; return; }
    const fa = state.lang === 'fa';
    if (['hls.js', 'html5-native'].includes(state.playing.activeEngine)) {
      const duration = Number(el.video.duration) || 0;
      if (!duration || !Number.isFinite(duration)) return; // metadata not ready yet
      state.vodResumePending = null;
      try {
        el.video.currentTime = Math.min(pending.pos, Math.max(0, duration - 10));
        showToast(`${fa ? 'ادامه از' : 'Resuming at'} ${formatVodMinutes(pending.pos)}`, 'good');
      } catch (_) { /* seek is best effort */ }
    } else if (state.playing.activeEngine === 'libvlc' && window.desktopAPI && window.desktopAPI.controlLibVlc) {
      const attemptId = activeLibVlcAttemptId;
      window.desktopAPI.controlLibVlc({ action: 'get-length-ms', attemptId }).then(res => {
        if (attemptId !== activeLibVlcAttemptId || !state.vodResumePending || state.vodResumePending !== pending || pending.applied) return;
        const lengthMs = res && res.ok ? Number(res.value) : 0;
        if (!lengthMs || lengthMs <= 0) return; // libVLC has no length yet; the next progress tick retries
        state.vodResumePending = null;
        const targetMs = Math.round(Math.min(pending.pos, Math.max(0, lengthMs / 1000 - 10)) * 1000);
        window.desktopAPI.controlLibVlc({ action: 'set-time-ms', value: Math.max(0, targetMs), attemptId }).catch(() => {});
        showToast(`${fa ? 'ادامه از' : 'Resuming at'} ${formatVodMinutes(pending.pos)}`, 'good');
      }).catch(() => { /* next tick retries */ });
    }
  }

  async function recordVodProgress(reason = 'pause') {
    try {
      const key = state.playing.channelKey;
      if (!isXtreamVodKey(key)) return;
      const engine = state.playing.activeEngine;
      let pos = 0;
      let dur = 0;
      if (['hls.js', 'html5-native'].includes(engine)) {
        pos = Number(el.video.currentTime) || 0;
        dur = Number(el.video.duration) || 0;
      } else if (engine === 'libvlc' && window.desktopAPI && window.desktopAPI.controlLibVlc) {
        const attemptId = activeLibVlcAttemptId;
        // Switch/stop deliberately collect the old position while teardown has
        // already cleared the active attempt. Other reasons must not write a
        // delayed response into a newer channel or playback attempt.
        const allowTeardown = reason === 'switch' || reason === 'stop';
        const isStaleProgress = () => !allowTeardown &&
          (attemptId !== activeLibVlcAttemptId || state.playing.channelKey !== key || state.playing.activeEngine !== 'libvlc');
        const time = await window.desktopAPI.controlLibVlc({ action: 'get-time-ms', attemptId }).catch(() => null);
        if (isStaleProgress()) return;
        const length = await window.desktopAPI.controlLibVlc({ action: 'get-length-ms', attemptId }).catch(() => null);
        if (isStaleProgress()) return;
        pos = (time && time.ok ? Number(time.value) : 0) / 1000;
        dur = (length && length.ok ? Number(length.value) : 0) / 1000;
      } else {
        return;
      }
      if (!Number.isFinite(pos) || pos <= 5) return;
      if (reason === 'ended' || (dur > 0 && pos >= dur - 5)) {
        if (state.xtreamProgress[key]) { delete state.xtreamProgress[key]; persist(); }
        return;
      }
      const channel = getChannelByKey(key);
      const previous = state.xtreamProgress[key] || {};
      state.xtreamProgress[key] = {
        pos: Math.min(pos, 100 * 3600 * 12),
        dur: dur > 0 ? dur : (Number(previous.dur) || 0),
        at: Date.now(),
        name: (channel && channel.name) || previous.name || '',
        url: (channel && channel.sources && channel.sources[0] && channel.sources[0].url) || previous.url || '',
        group: (channel && channel.group) || previous.group || '',
        logoUrl: (channel && channel.logoUrl) || previous.logoUrl || '',
      };
      persist();
    } catch (_) { /* progress is best effort */ }
  }

  function forgetVodProgress(key) {
    if (!isXtreamVodKey(key) || !state.xtreamProgress[key]) return;
    delete state.xtreamProgress[key];
    persist();
    renderXtreamVodPanel();
  }

  // --- Xtream account modal --------------------------------------------------

  function openXtreamModal() {
    if (!el.xtreamModal) return;
    el.xtreamModalServer.value = '';
    el.xtreamModalUser.value = '';
    el.xtreamModalPass.value = '';
    el.xtreamModalName.value = '';
    el.xtreamModalStatus.textContent = '';
    el.xtreamModalServer.placeholder = state.lang === 'fa' ? 'http://server.com:8080' : 'http://server.com:8080';
    el.xtreamModal.classList.add('show');
    el.xtreamModal.setAttribute('aria-hidden', 'false');
    setTimeout(() => el.xtreamModalServer.focus(), 50);
  }
  function closeXtreamModal() {
    if (!el.xtreamModal) return;
    el.xtreamModal.classList.remove('show');
    el.xtreamModal.setAttribute('aria-hidden', 'true');
  }
  function setXtreamModalStatus(message, kind) {
    if (!el.xtreamModalStatus) return;
    el.xtreamModalStatus.textContent = message || '';
    el.xtreamModalStatus.className = 'xtream-modal-status' + (kind ? ' ' + kind : '');
  }

  async function submitXtreamModal() {
    if (xtreamModalBusy) return;
    const P = xtreamPolicy();
    if (!P) return;
    const fa = state.lang === 'fa';
    const server = P.normalizeServerUrl(el.xtreamModalServer.value);
    const username = String(el.xtreamModalUser.value || '').trim();
    const password = String(el.xtreamModalPass.value || '');
    const name = String(el.xtreamModalName.value || '').trim();
    if (!server) {
      setXtreamModalStatus(fa ? 'آدرس سرور معتبر نیست. مثال: http://server.com:8080' : 'The server address is not valid. Example: http://server.com:8080', 'error');
      return;
    }
    if (!username || !password) {
      setXtreamModalStatus(fa ? 'نام کاربری و رمز عبور را وارد کنید.' : 'Enter the username and password.', 'error');
      return;
    }
    xtreamModalBusy = true;
    el.xtreamModalOk.disabled = true;
    setXtreamModalStatus(fa ? 'در حال بررسی اتصال…' : 'Checking the connection…', '');
    try {
      await xtreamCheckAccount(server, username, password);
      const id = 'xt_' + hashKey(P.accountFingerprint(server, username));
      const existing = getXtreamAccount(id);
      const host = P.serverHost(server);
      if (existing) {
        existing.server = server;
        existing.username = username;
        existing.password = password;
        if (name) existing.name = name.slice(0, 80);
        existing.lastSyncAt = 0;
      } else {
        state.xtreamAccounts.push({
          id,
          name: (name || host || 'Xtream').slice(0, 80),
          server,
          username,
          password,
          addedAt: Date.now(),
          lastSyncAt: 0,
          counts: null,
        });
      }
      persist();
      renderPacks();
      renderXtreamAccountsList();
      updateXtreamVodButton();
      closeXtreamModal();
      showToast(fa ? (existing ? 'اطلاعات حساب Xtream به‌روز شد.' : 'حساب Xtream اضافه شد.') : (existing ? 'Xtream account updated.' : 'Xtream account added.'), 'good');
      if (!existing) selectPack(id);
    } catch (error) {
      setXtreamModalStatus(xtreamErrorText(error), 'error');
      logEvent('warn', 'Xtream login failed: ' + (error.xtreamKind || 'network'));
    } finally {
      xtreamModalBusy = false;
      if (el.xtreamModalOk) el.xtreamModalOk.disabled = false;
    }
  }

  function renderXtreamAccountsList() {
    if (!el.xtreamAccountsList) return;
    const accounts = state.xtreamAccounts || [];
    if (el.xtreamAccountsCount) el.xtreamAccountsCount.textContent = String(accounts.length);
    if (!accounts.length) {
      el.xtreamAccountsList.innerHTML = `<div class="muted-note">${escapeHtml(t('xtreamNoAccounts'))}</div>`;
      return;
    }
    const fa = state.lang === 'fa';
    el.xtreamAccountsList.innerHTML = accounts.map(acc => `
      <div class="custom-source-row">
        <div class="custom-source-main">
          <div class="custom-source-name">🔑 ${escapeHtml(acc.name || 'Xtream')}</div>
          <div class="custom-source-url">${escapeHtml(xtreamPackSubtitle(acc))}${acc.username ? ` · ${escapeHtml(acc.username)}` : ''}</div>
        </div>
        <div class="hidden-item-actions">
          <button class="btn-secondary btn-small" data-xtream-refresh="${escapeHtml(acc.id)}">${escapeHtml(fa ? 'تازه‌سازی' : 'Refresh')}</button>
          <button class="btn-secondary btn-small" data-xtream-delete="${escapeHtml(acc.id)}">${escapeHtml(t('deleteSource'))}</button>
        </div>
      </div>
    `).join('');
    el.xtreamAccountsList.querySelectorAll('[data-xtream-refresh]').forEach(btn => {
      btn.addEventListener('click', async () => {
        const id = btn.getAttribute('data-xtream-refresh');
        const acc = getXtreamAccount(id);
        if (!acc) return;
        acc.lastSyncAt = 0;
        state.packCache.delete(id);
        persist();
        renderPacks();
        showToast(t('xtreamRefreshing'), '');
        if (state.activePackId === id) {
          try { await loadAndShowActivePack(true); } catch (_) { /* surfaced by the sync status */ }
        }
      });
    });
    el.xtreamAccountsList.querySelectorAll('[data-xtream-delete]').forEach(btn => {
      btn.addEventListener('click', async () => {
        const id = btn.getAttribute('data-xtream-delete');
        state.xtreamAccounts = (state.xtreamAccounts || []).filter(acc => acc.id !== id);
        state.xtreamCatalogByAccount.delete(id);
        for (const cacheKey of [...state.xtreamSeriesInfoCache.keys()]) {
          if (String(cacheKey).startsWith(id + ':')) state.xtreamSeriesInfoCache.delete(cacheKey);
        }
        for (const progressKey of Object.keys(state.xtreamProgress || {})) {
          if (String(progressKey).startsWith('xtvod:' + id + ':')) delete state.xtreamProgress[progressKey];
        }
        if (state.activePackId === id) {
          state.activePackId = 'full';
          selectPack('full');
        }
        persist();
        renderPacks();
        renderXtreamAccountsList();
        updateXtreamVodButton();
        await clearXtreamCatalogCache(id);
        logEvent('info', 'Xtream account deleted: ' + id);
      });
    });
  }

  function updateXtreamVodButton() {
    if (!el.btnXtreamVod) return;
    const show = (state.xtreamAccounts || []).length > 0 && !state.settings.kidsMode;
    el.btnXtreamVod.style.display = show ? '' : 'none';
  }

  // --- VOD panel -------------------------------------------------------------

  function openXtreamVodModal() {
    if (!el.vodModal) return;
    if (!(state.xtreamAccounts || []).length) {
      showToast(t('vodNotAvailable'), 'warn');
      return;
    }
    if (state.settings.kidsMode) {
      showToast(state.lang === 'fa' ? 'حالت کودک فعال است؛ فیلم و سریال در دسترس نیست.' : 'Kids mode is on; movies and series are unavailable.', 'warn');
      return;
    }
    el.vodModal.classList.add('show');
    el.vodModal.setAttribute('aria-hidden', 'false');
    if (!vodUi.accountId || !getXtreamAccount(vodUi.accountId)) vodUi.accountId = state.xtreamAccounts[0].id;
    vodUi.search = '';
    if (el.vodSearch) el.vodSearch.value = '';
    renderXtreamVodPanel();
  }
  function closeXtreamVodModal() {
    if (!el.vodModal) return;
    el.vodModal.classList.remove('show');
    el.vodModal.setAttribute('aria-hidden', 'true');
    vodUi.seriesId = null;
  }

  function vodMatchesSearch(item, query) {
    const raw = String(query || '').trim();
    if (!raw) return true;
    const haystack = `${item.name || ''} ${item.category || ''}`;
    if (typeof matchesFuzzySearch === 'function' && matchesFuzzySearch(raw, haystack)) return true;
    return normalizeText(haystack).includes(normalizeText(raw));
  }

  function vodProgressPercent(key) {
    const saved = state.xtreamProgress[key];
    if (!saved) return 0;
    const pos = Number(saved.pos) || 0;
    const dur = Number(saved.dur) || 0;
    if (dur <= 0) return 0;
    return Math.max(2, Math.min(96, Math.round(pos / dur * 100)));
  }

  function renderXtreamVodPanel() {
    if (!el.vodModal || !el.vodModal.classList.contains('show')) return;
    const fa = state.lang === 'fa';
    // Account switcher
    const accounts = state.xtreamAccounts || [];
    if (el.vodAccountSelect) {
      el.vodAccountSelect.innerHTML = accounts.map(acc =>
        `<option value="${escapeHtml(acc.id)}"${acc.id === vodUi.accountId ? ' selected' : ''}>${escapeHtml(acc.name || xtreamAccountFallbackTitle(acc.server))}</option>`
      ).join('');
      el.vodAccountSelect.style.display = accounts.length > 1 ? '' : 'none';
    }
    el.vodTabMovies.classList.toggle('active', vodUi.tab === 'movies');
    el.vodTabSeries.classList.toggle('active', vodUi.tab === 'series');
    el.vodTabMovies.textContent = t('vodMovies');
    el.vodTabSeries.textContent = t('vodSeries');

    const acc = getXtreamAccount(vodUi.accountId);
    if (!acc) {
      el.vodStatus.textContent = t('vodNotAvailable');
      el.vodGrid.innerHTML = '';
      el.vodContinueRow.style.display = 'none';
      return;
    }
    let catalog = state.xtreamCatalogByAccount.get(acc.id);
    if (!catalog) {
      el.vodStatus.textContent = t('vodLoading');
      el.vodGrid.innerHTML = '';
      el.vodContinueRow.style.display = 'none';
      el.vodSeriesDetail.style.display = 'none';
      if (!vodUi.loading) {
        vodUi.loading = true;
        loadXtreamCatalogCache(acc.id).then(cached => {
          if (cached && cached.catalog && !state.xtreamCatalogByAccount.get(acc.id)) {
            state.xtreamCatalogByAccount.set(acc.id, cached.catalog);
            catalog = cached.catalog;
          }
        }).catch(() => {}).finally(() => {
          vodUi.loading = false;
          if (!state.xtreamCatalogByAccount.get(acc.id)) {
            fetchXtreamCatalog(acc).then(fresh => {
              state.xtreamCatalogByAccount.set(acc.id, fresh);
              acc.lastSyncAt = Date.now();
              acc.counts = { live: fresh.live.length, movies: fresh.movies.length, series: fresh.series.length };
              persist();
              saveXtreamCatalogCache(acc.id, fresh);
            }).catch(error => {
              el.vodStatus.textContent = t('vodLoadFailed') + ' · ' + xtreamErrorText(error);
            }).finally(() => renderXtreamVodPanel());
          } else {
            renderXtreamVodPanel();
          }
        });
      }
      return;
    }

    vodUi.loading = false;
    el.vodStatus.textContent = '';
    renderXtreamVodContinue(acc, catalog);
    if (vodUi.seriesId) {
      renderXtreamSeriesDetail(acc, catalog);
      return;
    }
    el.vodSeriesDetail.style.display = 'none';
    el.vodGrid.style.display = '';
    renderXtreamVodGrid(acc, catalog);
  }

  function renderXtreamVodContinue(acc, catalog) {
    const fa = state.lang === 'fa';
    const prefix = 'xtvod:' + acc.id + ':';
    const entries = Object.entries(state.xtreamProgress || {})
      .filter(([key, rec]) => key.startsWith(prefix) && rec && Number(rec.pos) > 60)
      .sort((a, b) => (Number(b[1].at) || 0) - (Number(a[1].at) || 0))
      .slice(0, 12);
    if (!entries.length) {
      el.vodContinueRow.style.display = 'none';
      el.vodContinueRow.innerHTML = '';
      return;
    }
    el.vodContinueRow.style.display = '';
    el.vodContinueRow.innerHTML =
      `<div class="vod-continue-title">${escapeHtml(t('vodResume'))}</div>` +
      `<div class="vod-continue-list">` + entries.map(([key, rec]) => {
        const percent = vodProgressPercent(key);
        return `<div class="vod-continue-item" data-vod-resume="${escapeHtml(key)}">
          <div class="vod-continue-poster">${rec.logoUrl ? `<img src="${escapeHtml(rec.logoUrl)}" alt="" loading="lazy" onerror="this.style.display='none'">` : '🎬'}</div>
          <div class="vod-continue-meta">
            <div class="vod-continue-name">${escapeHtml(rec.name || 'VOD')}</div>
            <div class="vod-progress-bar"><span style="width:${percent}%"></span></div>
          </div>
          <button class="vod-continue-forget" data-vod-forget="${escapeHtml(key)}" title="${escapeHtml(fa ? 'از فهرست ادامه پاک کن' : 'Remove from Continue watching')}">✕</button>
        </div>`;
      }).join('') + `</div>`;
    el.vodContinueRow.querySelectorAll('[data-vod-resume]').forEach(item => {
      item.addEventListener('click', event => {
        if (event.target.closest('[data-vod-forget]')) return;
        const key = item.getAttribute('data-vod-resume');
        const channel = getChannelByKey(key);
        if (channel) playXtreamVodChannel(channel);
      });
    });
    el.vodContinueRow.querySelectorAll('[data-vod-forget]').forEach(btn => {
      btn.addEventListener('click', () => forgetVodProgress(btn.getAttribute('data-vod-forget')));
    });
  }

  function renderXtreamVodGrid(acc, catalog) {
    const fa = state.lang === 'fa';
    const isMovies = vodUi.tab === 'movies';
    const items = (isMovies ? catalog.movies : catalog.series)
      .filter(item => (vodUi.categoryId === '__all__' || item.categoryId === vodUi.categoryId))
      .filter(item => vodMatchesSearch(item, vodUi.search));
    // Category chips
    const cats = (isMovies ? catalog.cats.vod : catalog.cats.series).slice(0, 60);
    const counts = new Map();
    for (const item of (isMovies ? catalog.movies : catalog.series)) {
      counts.set(item.categoryId, (counts.get(item.categoryId) || 0) + 1);
    }
    const chips = [{ id: '__all__', name: t('vodAllCategories'), total: (isMovies ? catalog.movies : catalog.series).length }]
      .concat(cats.map(cat => ({ id: cat.id, name: cat.name, total: counts.get(cat.id) || 0 })));
    el.vodCategoryChips.innerHTML = chips.map(chip =>
      `<button class="vod-chip${chip.id === vodUi.categoryId ? ' active' : ''}" data-vod-cat="${escapeHtml(chip.id)}" title="${escapeHtml(chip.name)}">${escapeHtml(chip.name)} <span>${Number(chip.total).toLocaleString(fa ? 'fa-IR' : 'en-US')}</span></button>`
    ).join('');
    el.vodCategoryChips.querySelectorAll('[data-vod-cat]').forEach(chipBtn => {
      chipBtn.addEventListener('click', () => {
        vodUi.categoryId = chipBtn.getAttribute('data-vod-cat');
        vodUi.page = 1;
        renderXtreamVodPanel();
      });
    });

    const visible = items.slice(0, vodUi.page * XTREAM_VOD_PAGE_SIZE);
    el.vodGrid.innerHTML = visible.length === 0
      ? `<div class="muted-note vod-empty">${escapeHtml(t('vodEmpty'))}</div>`
      : visible.map(item => {
        const key = isMovies
          ? xtreamPolicy().vodChannelKey(acc.id, 'movie', item.streamId)
          : xtreamPolicy().vodChannelKey(acc.id, 'series', item.seriesId);
        const percent = vodProgressPercent(key);
        const sub = isMovies ? (item.category || '') : (item.genre || item.category || '');
        return `<button class="vod-card" data-vod-${isMovies ? 'movie' : 'series'}="${escapeHtml(isMovies ? item.streamId : item.seriesId)}" title="${escapeHtml(item.name)}">
          <span class="vod-poster">${item.poster ? `<img src="${escapeHtml(item.poster)}" alt="" loading="lazy" onerror="this.remove()">` : '🎬'}</span>
          ${percent ? `<span class="vod-progress-bar card"><span style="width:${percent}%"></span></span>` : ''}
          ${item.rating ? `<span class="vod-rating">★ ${escapeHtml(item.rating)}</span>` : ''}
          <span class="vod-card-name">${escapeHtml(item.name)}</span>
          ${sub ? `<span class="vod-card-sub">${escapeHtml(sub.slice(0, 40))}</span>` : ''}
        </button>`;
      }).join('');
    el.vodGrid.querySelectorAll('[data-vod-movie]').forEach(card => {
      card.addEventListener('click', () => {
        const streamId = card.getAttribute('data-vod-movie');
        const movie = catalog.movies.find(item => item.streamId === streamId);
        const channel = buildXtreamMovieChannel(acc, movie);
        if (channel) playXtreamVodChannel(channel);
      });
    });
    el.vodGrid.querySelectorAll('[data-vod-series]').forEach(card => {
      card.addEventListener('click', () => {
        vodUi.seriesId = card.getAttribute('data-vod-series');
        renderXtreamVodPanel();
      });
    });
    if (items.length > visible.length) {
      const more = document.createElement('button');
      more.className = 'btn-secondary btn-small vod-show-more';
      more.textContent = `${t('vodShowMore')} (${(items.length - visible.length).toLocaleString(fa ? 'fa-IR' : 'en-US')})`;
      more.addEventListener('click', () => { vodUi.page += 1; renderXtreamVodPanel(); });
      el.vodGrid.appendChild(more);
    }
  }

  async function fetchXtreamSeriesInfo(acc, seriesId) {
    const P = xtreamPolicy();
    const cacheKey = acc.id + ':' + seriesId;
    const cached = state.xtreamSeriesInfoCache.get(cacheKey);
    if (cached && (Date.now() - cached.ts) < XTREAM_SERIES_INFO_TTL_MS) return cached.info;
    const value = await xtreamFetchJson(P.buildPlayerApiUrl(acc.server, acc.username, acc.password, { action: 'get_series_info', series_id: seriesId }), 30000);
    const info = P.normalizeSeriesInfo(value);
    state.xtreamSeriesInfoCache.set(cacheKey, { ts: Date.now(), info });
    return info;
  }

  function renderXtreamSeriesDetail(acc, catalog) {
    const fa = state.lang === 'fa';
    const series = catalog.series.find(item => item.seriesId === vodUi.seriesId);
    el.vodGrid.style.display = 'none';
    el.vodSeriesDetail.style.display = '';
    if (!series) {
      vodUi.seriesId = null;
      renderXtreamVodPanel();
      return;
    }
    el.vodSeriesDetail.innerHTML = `
      <div class="vod-series-head">
        <button class="btn-secondary btn-small" id="vodSeriesBack">‹ ${escapeHtml(t('vodBack'))}</button>
        <div class="vod-series-title">${escapeHtml(series.name)}</div>
      </div>
      <div class="vod-series-info">
        <div class="vod-series-loading muted-note">${escapeHtml(t('vodLoading'))}</div>
      </div>`;
    document.getElementById('vodSeriesBack').addEventListener('click', () => {
      vodUi.seriesId = null;
      renderXtreamVodPanel();
    });
    fetchXtreamSeriesInfo(acc, series.seriesId).then(info => {
      if (!vodUi.seriesId || vodUi.seriesId !== series.seriesId) return;
      const seasons = info.seasons.length ? info.seasons : [...new Set(info.episodes.map(ep => ep.season))].map(season => ({ season }));
      let currentSeason = seasons.length ? seasons[0].season : null;
      if (info.episodes.length && !info.episodes.some(ep => ep.season === currentSeason)) currentSeason = info.episodes[0].season;
      const meta = [
        info.releaseDate || series.releaseDate || '',
        info.genre || series.genre || '',
        info.episodeRunTime ? `${fa ? 'هر قسمت' : 'runtime'} ${info.episodeRunTime} ${fa ? 'دقیقه' : 'min'}` : '',
      ].filter(Boolean).join(' · ');
      const plot = info.plot || series.plot || '';
      el.vodSeriesDetail.innerHTML = `
        <div class="vod-series-head">
          <button class="btn-secondary btn-small" id="vodSeriesBack">‹ ${escapeHtml(t('vodBack'))}</button>
          <div class="vod-series-title">${escapeHtml(series.name)}</div>
        </div>
        <div class="vod-series-meta">${escapeHtml(meta)}</div>
        ${plot ? `<div class="vod-series-plot">${escapeHtml(plot)}</div>` : ''}
        <div class="vod-season-chips">${seasons.map(season =>
          `<button class="vod-chip season${season.season === currentSeason ? ' active' : ''}" data-vod-season="${escapeHtml(season.season)}">${escapeHtml(`${t('vodSeason')} ${season.season}`)}</button>`
        ).join('')}</div>
        <div class="vod-episode-list" id="vodEpisodeList"></div>`;
      document.getElementById('vodSeriesBack').addEventListener('click', () => {
        vodUi.seriesId = null;
        renderXtreamVodPanel();
      });
      const episodeBox = document.getElementById('vodEpisodeList');
      const renderEpisodes = () => {
        el.vodSeriesDetail.querySelectorAll('[data-vod-season]').forEach(chip => {
          chip.classList.toggle('active', Number(chip.getAttribute('data-vod-season')) === Number(currentSeason));
          chip.onclick = () => { currentSeason = Number(chip.getAttribute('data-vod-season')); renderEpisodes(); };
        });
        const episodes = info.episodes.filter(ep => Number(ep.season) === Number(currentSeason));
        episodeBox.innerHTML = episodes.length === 0
          ? `<div class="muted-note">${escapeHtml(t('vodEmpty'))}</div>`
          : episodes.map(ep => {
            const channel = buildXtreamEpisodeChannel(acc, series, ep);
            const percent = channel ? vodProgressPercent(channel.key) : 0;
            return `<button class="vod-episode-row" data-vod-episode="${escapeHtml(ep.id)}" ${channel ? '' : 'disabled'}>
              <span class="vod-episode-num">${fa ? 'قسمت' : 'EP'} ${Number(ep.number).toLocaleString(fa ? 'fa-IR' : 'en-US')}</span>
              <span class="vod-episode-title">${escapeHtml(ep.title)}</span>
              ${percent ? `<span class="vod-progress-bar row"><span style="width:${percent}%"></span></span>` : ''}
            </button>`;
          }).join('');
        episodeBox.querySelectorAll('[data-vod-episode]').forEach(row => {
          row.addEventListener('click', () => {
            const episodeId = row.getAttribute('data-vod-episode');
            const episode = info.episodes.find(item => String(item.id) === String(episodeId));
            const channel = buildXtreamEpisodeChannel(acc, series, episode);
            if (channel) playXtreamVodChannel(channel);
          });
        });
      };
      renderEpisodes();
    }).catch(error => {
      if (!vodUi.seriesId || vodUi.seriesId !== series.seriesId) return;
      el.vodSeriesDetail.innerHTML = `
        <div class="vod-series-head">
          <button class="btn-secondary btn-small" id="vodSeriesBack">‹ ${escapeHtml(t('vodBack'))}</button>
          <div class="vod-series-title">${escapeHtml(series.name)}</div>
        </div>
        <div class="muted-note">${escapeHtml(t('vodLoadFailed'))} · ${escapeHtml(xtreamErrorText(error))}</div>`;
      document.getElementById('vodSeriesBack').addEventListener('click', () => {
        vodUi.seriesId = null;
        renderXtreamVodPanel();
      });
    });
  }

  // ---------------------------------------------------------------------------
  // Global search: channels (current pack, favorites, recents) + Xtream movies
  // and series in one dialog. Pure ranking lives in global-search-policy.js.
  // ---------------------------------------------------------------------------
  let globalSearchUi = { query: '', loadingAccounts: new Set() };

  function ensureXtreamCatalogForAccount(acc) {
    if (!acc) return Promise.resolve(null);
    const inMemory = state.xtreamCatalogByAccount.get(acc.id);
    if (inMemory) return Promise.resolve(inMemory);
    return loadXtreamCatalogCache(acc.id).then(cached => {
      if (cached && cached.catalog && !state.xtreamCatalogByAccount.get(acc.id)) {
        state.xtreamCatalogByAccount.set(acc.id, cached.catalog);
        return cached.catalog;
      }
      if (globalSearchUi.loadingAccounts.has(acc.id)) return null;
      globalSearchUi.loadingAccounts.add(acc.id);
      return fetchXtreamCatalog(acc).then(fresh => {
        state.xtreamCatalogByAccount.set(acc.id, fresh);
        acc.lastSyncAt = Date.now();
        acc.counts = { live: fresh.live.length, movies: fresh.movies.length, series: fresh.series.length };
        persist();
        saveXtreamCatalogCache(acc.id, fresh);
        return fresh;
      }).catch(() => null).finally(() => {
        globalSearchUi.loadingAccounts.delete(acc.id);
      });
    });
  }

  function collectGlobalSearchChannels(query) {
    const P = window.GlobalSearchPolicy;
    const normalize = value => normalizeSearchText(value);
    const fuzzy = (q, hay) => matchesFuzzySearch(q, hay);
    const pool = dedupeGlobalChannels();
    return P.searchItems(pool, query, { normalize, fuzzy, limit: P.MAX_PER_SECTION });
  }

  function dedupeGlobalChannels() {
    const seen = new Set();
    const pool = [];
    const push = channel => {
      if (!channel || !channel.key || seen.has(channel.key)) return;
      if (state.hiddenChannels[channel.key] && !state.settings.showHidden) return;
      seen.add(channel.key);
      pool.push(channel);
    };
    for (const channel of state.channels || []) push(channel);
    for (const fav of Object.values(state.favorites || {})) push(fav);
    for (const rec of state.recent || []) push(rec);
    return pool;
  }

  function collectGlobalSearchVod(query) {
    const P = window.GlobalSearchPolicy;
    const normalize = value => normalizeSearchText(value);
    const fuzzy = (q, hay) => matchesFuzzySearch(q, hay);
    const movies = [];
    const series = [];
    for (const acc of state.xtreamAccounts || []) {
      const catalog = state.xtreamCatalogByAccount.get(acc.id);
      if (!catalog) continue;
      for (const movie of catalog.movies || []) movies.push({ ...movie, accountId: acc.id, accountName: acc.name });
      for (const item of catalog.series || []) series.push({ ...item, accountId: acc.id, accountName: acc.name });
    }
    return {
      movies: P.searchItems(movies, query, { normalize, fuzzy, limit: P.MAX_PER_SECTION }),
      series: P.searchItems(series, query, { normalize, fuzzy, limit: P.MAX_PER_SECTION }),
    };
  }

  function renderGlobalSearch() {
    if (!el.globalSearchModal || !el.globalSearchModal.classList.contains('show')) return;
    const fa = state.lang === 'fa';
    const query = globalSearchUi.query;
    const channels = collectGlobalSearchChannels(query);
    const vod = (state.settings.kidsMode || !(state.xtreamAccounts || []).length)
      ? { movies: [], series: [] }
      : collectGlobalSearchVod(query);
    const total = channels.length + vod.movies.length + vod.series.length;
    if (el.globalSearchEmpty) {
      el.globalSearchEmpty.style.display = total ? 'none' : '';
      el.globalSearchEmpty.textContent = query.trim().length < window.GlobalSearchPolicy.MIN_QUERY_LENGTH
        ? t('globalSearchHint')
        : t('globalSearchNoResults');
    }
    // Channels section
    if (el.globalSearchChannels) {
      el.globalSearchChannels.style.display = channels.length ? '' : 'none';
      el.globalSearchChannels.innerHTML = (channels.length
        ? `<div class="gs-section-title">${escapeHtml(t('globalSearchChannels'))} <span>${channels.length.toLocaleString(fa ? 'fa-IR' : 'en-US')}</span></div>`
          + channels.map(channel => `
            <button class="gs-row" data-gs-channel="${escapeHtml(channel.key)}">
              <span class="gs-logo">${channel.logoUrl ? `<img src="${escapeHtml(channel.logoUrl)}" alt="" loading="lazy" onerror="this.style.display='none'">` : '📺'}</span>
              <span class="gs-name">${escapeHtml(channelDisplayName(channel))}</span>
              <span class="gs-sub">${escapeHtml(displayGroupName(channel.group || ''))}</span>
            </button>`).join('')
        : '');
      el.globalSearchChannels.querySelectorAll('[data-gs-channel]').forEach(row => {
        row.addEventListener('click', () => {
          const channel = getChannelByKey(row.getAttribute('data-gs-channel'));
          closeGlobalSearchModal();
          if (channel) { selectChannel(channel.key, true); }
        });
      });
    }
    // VOD sections
    if (el.globalSearchVod) {
      const hasVod = vod.movies.length + vod.series.length > 0;
      el.globalSearchVod.style.display = hasVod ? '' : 'none';
      el.globalSearchVod.innerHTML = (vod.movies.length
        ? `<div class="gs-section-title">${escapeHtml(t('vodMovies'))} <span>${vod.movies.length.toLocaleString(fa ? 'fa-IR' : 'en-US')}</span></div>
           <div class="gs-cards">` + vod.movies.map(movie => `
             <button class="gs-card" data-gs-movie="${escapeHtml(movie.streamId)}" data-gs-account="${escapeHtml(movie.accountId)}" title="${escapeHtml(movie.name)}">
               <span class="gs-poster">${movie.poster ? `<img src="${escapeHtml(movie.poster)}" alt="" loading="lazy" onerror="this.remove()">` : '🎬'}</span>
               <span class="gs-card-name">${escapeHtml(movie.name)}</span>
             </button>`).join('') + `</div>`
        : '')
        + (vod.series.length
          ? `<div class="gs-section-title">${escapeHtml(t('vodSeries'))} <span>${vod.series.length.toLocaleString(fa ? 'fa-IR' : 'en-US')}</span></div>
             <div class="gs-cards">` + vod.series.map(item => `
               <button class="gs-card" data-gs-series="${escapeHtml(item.seriesId)}" data-gs-account="${escapeHtml(item.accountId)}" title="${escapeHtml(item.name)}">
                 <span class="gs-poster">${item.poster ? `<img src="${escapeHtml(item.poster)}" alt="" loading="lazy" onerror="this.remove()">` : '📺'}</span>
                 <span class="gs-card-name">${escapeHtml(item.name)}</span>
               </button>`).join('') + `</div>`
          : '');
      el.globalSearchVod.querySelectorAll('[data-gs-movie]').forEach(card => {
        card.addEventListener('click', () => {
          const acc = getXtreamAccount(card.getAttribute('data-gs-account'));
          const movie = (state.xtreamCatalogByAccount.get(acc && acc.id) || { movies: [] }).movies.find(item => item.streamId === card.getAttribute('data-gs-movie'));
          const channel = buildXtreamMovieChannel(acc, movie);
          closeGlobalSearchModal();
          if (channel) playXtreamVodChannel(channel);
        });
      });
      el.globalSearchVod.querySelectorAll('[data-gs-series]').forEach(card => {
        card.addEventListener('click', () => {
          const acc = getXtreamAccount(card.getAttribute('data-gs-account'));
          const seriesId = card.getAttribute('data-gs-series');
          const item = (state.xtreamCatalogByAccount.get(acc && acc.id) || { series: [] }).series.find(entry => entry.seriesId === seriesId);
          if (!acc || !item) return;
          closeGlobalSearchModal();
          vodUi.accountId = acc.id;
          vodUi.tab = 'series';
          vodUi.categoryId = '__all__';
          vodUi.page = 1;
          vodUi.seriesId = seriesId;
          openXtreamVodModal();
          renderXtreamVodPanel();
        });
      });
    }
  }

  function openGlobalSearchModal(prefill = '') {
    if (!el.globalSearchModal) return;
    el.globalSearchModal.classList.add('show');
    el.globalSearchModal.setAttribute('aria-hidden', 'false');
    globalSearchUi.query = String(prefill || '').trim();
    if (el.globalSearchInput) el.globalSearchInput.value = globalSearchUi.query;
    renderGlobalSearch();
    // Catalogs that are only on disk come in without blocking the dialog.
    for (const acc of state.xtreamAccounts || []) {
      if (!state.xtreamCatalogByAccount.get(acc.id)) {
        ensureXtreamCatalogForAccount(acc).then(() => renderGlobalSearch()).catch(() => {});
      }
    }
    setTimeout(() => { if (el.globalSearchInput) el.globalSearchInput.focus(); }, 50);
  }
  function closeGlobalSearchModal() {
    if (!el.globalSearchModal) return;
    el.globalSearchModal.classList.remove('show');
    el.globalSearchModal.setAttribute('aria-hidden', 'true');
  }

  // ---------------------------------------------------------------------------
  // Catch-up (Xtream archive): finished programmes of an archive-enabled live
  // channel are listed in the info panel and play from their utc window.
  // ---------------------------------------------------------------------------
  function channelSupportsCatchup(channel) {
    return !!(channel && channel.isXtream && channel.xtreamArchive && Number(channel.xtreamArchiveDuration) > 0 &&
      xtreamPolicy() && !channel.isCatchup);
  }

  function recentCatchupProgrammes(channel, maxItems = 8) {
    if (!state.epg || !state.epg.loaded) return [];
    const list = getEpgListForChannel(channel);
    if (!list || !list.length) return [];
    const nowRaw = Date.now();
    const durationHours = Number(channel.xtreamArchiveDuration) || 0;
    const windowMs = durationHours > 0 ? durationHours * 3600 * 1000 : 24 * 3600 * 1000;
    const finished = [];
    for (let i = list.length - 1; i >= 0 && finished.length < maxItems; i--) {
      const item = list[i];
      // List times are raw server-epoch milliseconds; the EPG offset is display-only.
      if (!(item.e <= nowRaw)) continue; // only finished programmes
      if (nowRaw - item.e > windowMs) break; // older than the archive keeps
      finished.push(item);
    }
    return finished;
  }

  function playCatchupProgramme(channel, programme) {
    if (!channel || !programme) return;
    const P = xtreamPolicy();
    if (!P) return;
    const acc = getXtreamAccount(String(channel.packId || ''));
    if (!acc) { showToast(t('vodNotAvailable'), 'warn'); return; }
    const startEpoch = Math.round(Number(programme.s) / 1000);
    const endEpoch = Math.round(Number(programme.e) / 1000);
    const urls = P.buildCatchupUrls(acc.server, acc.username, acc.password, channel.xtreamStreamId, startEpoch, endEpoch, Number(channel.xtreamArchiveDuration) || 0, Math.floor(Date.now() / 1000));
    if (!urls.length) {
      showToast(state.lang === 'fa' ? 'این برنامه دیگر در آرشیو سرور نیست.' : 'This programme is no longer in the server archive.', 'warn');
      return;
    }
    const catchupChannel = {
      key: P.catchupChannelKey(acc.id, channel.xtreamStreamId, startEpoch, endEpoch),
      packId: acc.id,
      name: `${channelDisplayName(channel)} — ${programme.t || ''}`.slice(0, 200),
      group: channel.group || '',
      tvgId: channel.tvgId || '', tvgName: '', originalTvgId: '',
      logoUrl: channel.logoUrl || '',
      country: '', language: '', quality: '',
      sources: urls.map((url, index) => ({
        url,
        label: index === 0 ? 'Catch-up HLS' : 'Catch-up TS',
        quality: '', userAgent: '', referer: '', origin: '', isBackup: false,
      })),
      isCatchup: true,
    };
    // playChannelByKey resolves the key through the session index, so the
    // synthetic channel must be registered first.
    xtreamVodChannelIndex.set(catchupChannel.key, catchupChannel);
    playChannelByKey(catchupChannel.key);
  }

  function renderCatchupList(channel) {
    const box = document.getElementById('infoCatchup');
    if (!box) return;
    const fa = state.lang === 'fa';
    if (!channelSupportsCatchup(channel)) { box.style.display = 'none'; box.innerHTML = ''; return; }
    const programmes = recentCatchupProgrammes(channel);
    if (!programmes.length) { box.style.display = 'none'; box.innerHTML = ''; return; }
    const fmt = ms => { const d = new Date(ms); return d.toLocaleTimeString(fa ? 'fa-IR' : 'en-US', { hour: '2-digit', minute: '2-digit' }); };
    box.style.display = '';
    box.innerHTML = `<div class="catchup-title">${escapeHtml(t('catchupTitle'))}</div>` +
      `<div class="catchup-list">` + programmes.map(programme => `
        <button class="catchup-row" data-catchup-start="${Math.round(Number(programme.s) / 1000)}" data-catchup-end="${Math.round(Number(programme.e) / 1000)}" title="${escapeHtml(programme.t || '')}">
          <span class="catchup-time">${escapeHtml(fmt(Number(programme.s)))}</span>
          <span class="catchup-name">${escapeHtml(programme.t || '—')}</span>
          <span class="catchup-play">▶</span>
        </button>`).join('') + `</div>`;
    box.querySelectorAll('[data-catchup-start]').forEach(row => {
      row.addEventListener('click', () => {
        const programme = { s: Number(row.getAttribute('data-catchup-start')) * 1000, e: Number(row.getAttribute('data-catchup-end')) * 1000, t: row.querySelector('.catchup-name') ? row.querySelector('.catchup-name').textContent : '' };
        playCatchupProgramme(channel, programme);
      });
    });
  }

  // ---------------------------------------------------------------------------
  // Recording: writes the stream to disk from the main process, independent of
  // playback. Decisions live in recording-policy.js, the writer in stream-recorder.js.
  // ---------------------------------------------------------------------------
  let recordingStatusTimer = null;
  const scheduledRecordingStarted = new Set(); // reminder ids already started in this session
  const scheduledRecordingSkipped = new Set(); // over-cap programmes rejected once, with a visible warning
  const scheduledRecordingCancelled = new Set(); // reminder ids the user stopped manually

  function recordingIpcAvailable() {
    return !!(window.desktopAPI && window.desktopAPI.recordingStart && window.desktopAPI.recordingStop);
  }

  function currentRecordingTargetChannel() {
    const key = state.playing.channelKey || state.selectedChannelKey;
    return getChannelByKey(key);
  }

  function updateRecordingUi() {
    if (!el.btnRecord) return;
    const rec = state.recording;
    const fa = state.lang === 'fa';
    el.btnRecord.classList.toggle('recording-active', !!rec.active);
    el.btnRecord.textContent = rec.active ? '■' : '⏺';
    el.btnRecord.title = rec.active
      ? `${fa ? 'توقف ضبط' : 'Stop recording'} · ${rec.channelName || ''}`
      : (fa ? 'ضبط کانال' : 'Record channel');
    if (el.recordingStatusCard) {
      if (el.recordingStatusText) {
        el.recordingStatusText.style.display = rec.active || rec.file ? '' : 'none';
        el.recordingStatusText.textContent = rec.active
          ? `${fa ? 'در حال ضبط' : 'Recording'}: ${rec.channelName || ''} · ${window.RecordingPolicy.formatRecordingDuration((Date.now() - rec.startedAt) / 1000)}` +
            (rec.reminderId ? ` · ${fa ? 'ضبط زمان‌بندی‌شده' : 'scheduled'}` : '')
          : (rec.file ? `${fa ? 'آخرین ضبط' : 'Last recording'}: ${String(rec.file).split(/[\\/]/).pop()}` : '');
      }
      if (el.btnRecordingToggle) el.btnRecordingToggle.textContent = rec.active ? (fa ? 'توقف ضبط' : 'Stop recording') : (fa ? 'شروع ضبط' : 'Start recording');
    }
  }

  function startRecordingFor(channel, sourceIndex, opts = {}) {
    const P = window.RecordingPolicy;
    if (!recordingIpcAvailable()) {
      showToast(state.lang === 'fa' ? 'ضبط در این نسخه در دسترس نیست.' : 'Recording is not available in this build.', 'error');
      return Promise.resolve(false);
    }
    if (state.recording.active) {
      showToast(state.lang === 'fa' ? 'یک ضبط همین حالا در جریان است؛ اول آن را متوقف کنید.' : 'A recording is already running; stop it first.', 'warn');
      return Promise.resolve(false);
    }
    if (!channel) return Promise.resolve(false);
    if (refuseIfLocked(channel)) return Promise.resolve(false);
    const pick = (sourceIndex != null && (channel.sources || [])[sourceIndex])
      ? P.pickRecordingSource({ sources: [channel.sources[sourceIndex]], _forced: true })
      : null;
    const chosen = pick || P.pickRecordingSource(channel);
    if (!chosen) {
      showToast(state.lang === 'fa' ? 'هیچ لینکی از این کانال قابل ضبط نیست.' : 'No link of this channel can be recorded.', 'error');
      return Promise.resolve(false);
    }
    const headers = getEffectiveStreamHeaders(chosen.source || (channel.sources || [])[chosen.index] || {});
    const requestedDuration = opts.maxDurationSec != null ? Number(opts.maxDurationSec) : P.MAX_DURATION_SEC;
    const maxDurationSec = Math.max(10, Math.min(P.MAX_DURATION_SEC,
      Number.isFinite(requestedDuration) ? Math.round(requestedDuration) : P.MAX_DURATION_SEC));
    return window.desktopAPI.recordingStart({
      url: chosen.url,
      headers,
      fileNameStem: P.sanitizeRecordingName(channelDisplayName(channel)),
      maxDurationSec,
      maxBytes: P.MAX_BYTES,
    }).then(result => {
      if (!result || !result.ok) {
        const fa = state.lang === 'fa';
        const reason = result && result.kind === 'busy' ? (fa ? 'ضبط دیگری فعال است.' : 'Another recording is active.')
          : result && result.kind === 'invalid-request' ? (fa ? 'این لینک قابل ضبط نیست.' : 'This link cannot be recorded.')
          : (fa ? 'شروع ضبط ناموفق بود.' + (result && result.error ? ' ' + result.error : '') : 'Could not start recording.' + (result && result.error ? ' ' + result.error : ''));
        showToast(reason, 'error');
        logEvent('warn', 'Recording failed to start: ' + ((result && (result.kind + ' ' + (result.error || ''))) || 'unknown'));
        return false;
      }
      state.recording = {
        active: true,
        channelKey: channel.key,
        channelName: channelDisplayName(channel),
        sourceIndex: chosen.index,
        startedAt: Date.now(),
        file: result.file || '',
        reminderId: opts.reminderId || '',
        kind: result.kind || chosen.kind,
      };
      logEvent('good', `Recording started: ${state.recording.channelName} (${state.recording.kind})`);
      showToast(state.lang === 'fa' ? 'ضبط شروع شد.' : 'Recording started.', 'good');
      updateRecordingUi();
      scheduleRecordingStatusPolling();
      return true;
    }).catch(error => {
      logEvent('error', 'Recording start IPC failed: ' + (error && error.message ? error.message : error));
      showToast(state.lang === 'fa' ? 'شروع ضبط ناموفق بود.' : 'Could not start recording.', 'error');
      return false;
    });
  }

  function stopRecordingSession(reason = 'user') {
    if (!state.recording.active) return Promise.resolve(null);
    const rec = { ...state.recording };
    const stopReason = reason === 'schedule-end' ? 'schedule-end' : 'user';
    // Only a manual stop cancels a reminder for the rest of this session. The
    // normal programme-end stop is already covered by scheduledRecordingStarted.
    if (rec.reminderId && stopReason === 'user') scheduledRecordingCancelled.add(rec.reminderId);
    return window.desktopAPI.recordingStop({ reason: stopReason }).then(result => {
      state.recording = { active: false, channelKey: '', channelName: '', sourceIndex: -1, startedAt: 0, file: (result && result.file) || rec.file, reminderId: '', kind: '' };
      if (result && result.ok) {
        const minutes = Math.round((result.durationSec || 0) / 60);
        logEvent('good', `Recording saved: ${result.file} (${result.bytes || 0} bytes, ${minutes} min)`);
        showToast(state.lang === 'fa'
          ? `ضبط ذخیره شد · ${minutes.toLocaleString('fa-IR')} دقیقه`
          : `Recording saved · ${minutes} min`, 'good');
      } else {
        logEvent('warn', 'Recording stop returned no summary');
      }
      updateRecordingUi();
      scheduleRecordingStatusPolling();
      return result;
    }).catch(error => {
      state.recording = { ...state.recording, active: false, reminderId: '' };
      updateRecordingUi();
      logEvent('error', 'Recording stop IPC failed: ' + (error && error.message ? error.message : error));
      return null;
    });
  }

  // The main process may finish a recording on its own (duration cap, server
  // dropped). Poll only while a recording is believed to be active.
  function scheduleRecordingStatusPolling() {
    if (recordingStatusTimer) { clearTimeout(recordingStatusTimer); recordingStatusTimer = null; }
    if (!state.recording.active || !recordingIpcAvailable()) { updateRecordingUi(); return; }
    recordingStatusTimer = setTimeout(() => {
      recordingStatusTimer = null;
      window.desktopAPI.recordingStatus().then(status => {
        if (state.recording.active && status && status.active === false) {
          state.recording = {
            ...state.recording,
            active: false,
            reminderId: '',
            file: typeof status.file === 'string' ? status.file : ((status.lastSummary && status.lastSummary.file) || ''),
          };
          const fa = state.lang === 'fa';
          if (status.lastSummary) {
            showToast(fa ? 'ضبط تمام شد و ذخیره شد.' : 'Recording finished and was saved.', 'good');
            logEvent('good', `Recording finished: ${status.lastSummary.file} (${status.lastSummary.bytes || 0} bytes, reason ${status.lastSummary.reason || ''})`);
          } else if (status.error) {
            showToast(fa ? 'ضبط با خطا متوقف شد.' : 'Recording stopped with an error.', 'error');
            logEvent('warn', 'Recording stopped with error: ' + status.error);
          }
        }
        updateRecordingUi();
        scheduleRecordingStatusPolling();
      }).catch(() => { scheduleRecordingStatusPolling(); });
    }, window.RecordingPolicy.STATUS_POLL_MS);
  }

  function toggleRecordingForCurrentChannel() {
    if (state.recording.active) { stopRecordingSession('user'); return; }
    const channel = currentRecordingTargetChannel();
    if (!channel) { showToast(t('recordingNoChannel'), 'warn'); return; }
    startRecordingFor(channel, state.playing.channelKey === channel.key ? state.playing.sourceIndex : null);
  }

  // Scheduled recordings ride on the reminder list: a reminder flagged with
  // `record` starts and stops its recording inside checkRemindersDue().
  function handleScheduledRecordings() {
    if (!recordingIpcAvailable()) return;
    const now = Date.now();
    const P = window.RecordingPolicy;
    for (const reminder of state.reminders || []) {
      if (!P.isRecordableReminder(reminder)) continue;
      if (P.shouldAutoStopRecording(reminder, now)) {
        if (state.recording.active && state.recording.reminderId === reminder.id) {
          stopRecordingSession('schedule-end');
        }
        continue;
      }
      if (!P.shouldAutoStartRecording(reminder, now)) continue;
      if (scheduledRecordingStarted.has(reminder.id) || scheduledRecordingSkipped.has(reminder.id) || scheduledRecordingCancelled.has(reminder.id)) continue;
      if (state.recording.active) continue;
      const channel = getChannelByKey(reminder.channelKey);
      if (!channel || !channel.sources || !channel.sources.length) continue;
      if (isChannelLocked(channel)) { scheduledRecordingStarted.add(reminder.id); continue; }
      // A scheduled recording promises the whole programme. Do not silently
      // truncate a longer one at the 4-hour safety cap; reject it visibly once.
      if (!P.canRecordWholeReminder(reminder)) {
        scheduledRecordingSkipped.add(reminder.id);
        showToast(state.lang === 'fa'
          ? 'این برنامه طولانی‌تر از سقف ۴ ساعت ضبط است؛ ضبط خودکار انجام نشد.'
          : 'This programme is longer than the 4-hour recording cap; automatic recording was not started.', 'warn');
        continue;
      }
      const maxDurationSec = Math.min(P.MAX_DURATION_SEC, P.scheduledRecordingDurationSec(reminder, now));
      scheduledRecordingStarted.add(reminder.id);
      startRecordingFor(channel, null, { reminderId: reminder.id, maxDurationSec }).then(started => {
        // Keep the id while IPC is pending to prevent duplicate starts, but a
        // failed attempt must be eligible on a later reminder check.
        if (!started) scheduledRecordingStarted.delete(reminder.id);
      });
    }
  }

  // ---------------------------------------------------------------------------
  // URL modal
  // ---------------------------------------------------------------------------
  function openUrlModal() {
    el.urlModalName.value = '';
    el.urlModalUrl.value = '';
    el.urlModal.classList.add('show');
    el.urlModal.setAttribute('aria-hidden', 'false');
    setTimeout(() => el.urlModalUrl.focus(), 50);
  }
  function closeUrlModal() {
    el.urlModal.classList.remove('show');
    el.urlModal.setAttribute('aria-hidden', 'true');
  }
  function updateKeyboardShortcutButtons() {
    if (!el.keyboardShortcutsModal) return;
    const bindings = window.KeyboardShortcutPolicy.normalizeBindings(state.settings.keyboardShortcuts);
    state.settings.keyboardShortcuts = bindings;
    el.keyboardShortcutsModal.querySelectorAll('[data-shortcut-action]').forEach(button => {
      const action = button.getAttribute('data-shortcut-action');
      const recording = keyboardShortcutRecordingAction === action;
      button.textContent = recording ? '…' : window.KeyboardShortcutPolicy.formatShortcutKey(bindings[action]);
      button.classList.toggle('is-recording', recording);
      const actionLabel = button.previousElementSibling && button.previousElementSibling.textContent || action;
      button.setAttribute('aria-label', `${actionLabel}: ${recording ? t('keyboardShortcutRecording') : button.textContent}`);
    });
    if (el.keyboardShortcutCaptureHint) {
      el.keyboardShortcutCaptureHint.textContent = keyboardShortcutRecordingAction
        ? t('keyboardShortcutRecording')
        : t('keyboardShortcutCaptureHint');
    }
  }

  function beginKeyboardShortcutRecording(action) {
    if (!window.KeyboardShortcutPolicy.ACTIONS.includes(action)) return;
    keyboardShortcutRecordingAction = action;
    updateKeyboardShortcutButtons();
  }

  function handleKeyboardShortcutRecording(event) {
    if (!keyboardShortcutRecordingAction) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    if (event.key === 'Escape') {
      keyboardShortcutRecordingAction = '';
      updateKeyboardShortcutButtons();
      return;
    }
    if (event.ctrlKey || event.metaKey || event.altKey) return;
    const result = window.KeyboardShortcutPolicy.rebind(
      state.settings.keyboardShortcuts,
      keyboardShortcutRecordingAction,
      event.code,
    );
    if (!result.ok) {
      showToast(t('keyboardShortcutUnsupportedKey'), 'warn');
      return;
    }
    state.settings.keyboardShortcuts = result.bindings;
    keyboardShortcutRecordingAction = '';
    persist();
    updateKeyboardShortcutButtons();
    showToast(t('keyboardShortcutSaved'), 'good');
  }

  function resetKeyboardShortcuts() {
    state.settings.keyboardShortcuts = window.KeyboardShortcutPolicy.normalizeBindings(window.KeyboardShortcutPolicy.DEFAULTS);
    keyboardShortcutRecordingAction = '';
    persist();
    updateKeyboardShortcutButtons();
    showToast(t('keyboardShortcutsReset'), 'good');
  }

  function setKeyboardShortcutsOpen(open) {
    if (!el.keyboardShortcutsModal) return;
    if (!open) keyboardShortcutRecordingAction = '';
    el.keyboardShortcutsModal.classList.toggle('show', !!open);
    el.keyboardShortcutsModal.setAttribute('aria-hidden', open ? 'false' : 'true');
    if (open) updateKeyboardShortcutButtons();
    if (open && el.keyboardShortcutsClose) setTimeout(() => el.keyboardShortcutsClose.focus(), 0);
    else if (el.btnKeyboardHelp) el.btnKeyboardHelp.focus();
  }
  function submitUrlModal() {
    const name = el.urlModalName.value.trim();
    const url = el.urlModalUrl.value.trim();
    if (!url || !/^https?:\/\//i.test(url)) {
      showToast(t('invalidUrl'), 'error');
      return;
    }
    let host = '';
    try { host = new URL(url).hostname; } catch (_) { /* reported below */ }
    if (!host) { showToast(t('invalidUrl'), 'error'); return; }
    const id = 'custom_' + hashKey(url + '|' + Date.now());
    const src = {
      id,
      name: name || host,
      url,
      _local: false,
    };
    state.customSources.push(src);
    persist();
    renderPacks();
    closeUrlModal();
    showToast(t('urlAdded'), 'good');
    selectPack(id);
  }

  function getHeaderEditorContext() {
    const channelKey = state.playing.channelKey || state.selectedChannelKey;
    const channel = getChannelByKey(channelKey);
    if (!channel || !Array.isArray(channel.sources) || !channel.sources.length) return null;
    const sourceIndex = state.playing.channelKey === channel.key
      ? Math.max(0, Math.min(channel.sources.length - 1, Number(state.playing.sourceIndex) || 0))
      : 0;
    const source = channel.sources[sourceIndex];
    return source && safeHttpUrl(source.url) ? { channel, source, sourceIndex, key: streamHeaderOverrideKey(source) } : null;
  }

  function openStreamHeadersModal() {
    const context = getHeaderEditorContext();
    if (!context) { showToast(t('headerNoStream'), 'warn'); return; }
    const headers = getEffectiveStreamHeaders(context.source);
    let host = '';
    try { host = new URL(context.source.url).hostname; } catch (_) {}
    el.streamHeadersSource.textContent = `${channelDisplayName(context.channel)} · ${host} · ${t('source')} ${context.sourceIndex + 1}/${context.channel.sources.length}`;
    el.streamHeaderUserAgent.value = headers.userAgent;
    el.streamHeaderReferer.value = headers.referer;
    el.streamHeaderOrigin.value = headers.origin;
    el.streamHeadersModal.dataset.channelKey = context.channel.key;
    el.streamHeadersModal.dataset.sourceIndex = String(context.sourceIndex);
    el.streamHeadersModal.dataset.sourceKey = context.key;
    el.streamHeadersModal.classList.add('show');
    el.streamHeadersModal.setAttribute('aria-hidden', 'false');
    setTimeout(() => el.streamHeaderUserAgent.focus(), 50);
  }

  function closeStreamHeadersModal() {
    el.streamHeadersModal.classList.remove('show');
    el.streamHeadersModal.setAttribute('aria-hidden', 'true');
    delete el.streamHeadersModal.dataset.channelKey;
    delete el.streamHeadersModal.dataset.sourceIndex;
    delete el.streamHeadersModal.dataset.sourceKey;
  }

  function getHeaderEditorSource() {
    const channel = getChannelByKey(el.streamHeadersModal.dataset.channelKey);
    const sourceIndex = Number(el.streamHeadersModal.dataset.sourceIndex);
    const source = channel && channel.sources && channel.sources[sourceIndex];
    if (!source || streamHeaderOverrideKey(source) !== el.streamHeadersModal.dataset.sourceKey) return null;
    return { channel, source, sourceIndex, key: el.streamHeadersModal.dataset.sourceKey };
  }

  function restartSourceAfterHeaderChange(channel, sourceIndex) {
    if (state.playing.channelKey !== channel.key || state.playing.sourceIndex !== sourceIndex) return;
    state.playing.failedSources.delete(sourceIndex);
    nativeFallbackSources = new Set();
    libVlcFallbackSources = new Set();
    const requestId = ++playbackRequestId;
    playCurrentSource(channel, { playbackRequestId: requestId });
  }

  function saveStreamHeaders() {
    const context = getHeaderEditorSource();
    if (!context) { closeStreamHeadersModal(); return; }
    const referer = normalizeStreamHeaderUrl(el.streamHeaderReferer.value);
    const origin = normalizeStreamHeaderUrl(el.streamHeaderOrigin.value, true);
    if (referer === null || origin === null) { showToast(t('headerInvalid'), 'error'); return; }
    const headers = {
      userAgent: cleanStreamHeaderValue(el.streamHeaderUserAgent.value, 512),
      referer,
      origin,
    };
    state.streamHeaderOverrides[context.key] = headers;
    const overrideKeys = Object.keys(state.streamHeaderOverrides);
    while (overrideKeys.length > 500) delete state.streamHeaderOverrides[overrideKeys.shift()];
    persist();
    closeStreamHeadersModal();
    renderMirrorsList(context.channel);
    showToast(t('headerSaved'), 'good');
    restartSourceAfterHeaderChange(context.channel, context.sourceIndex);
  }

  function resetStreamHeaders() {
    const context = getHeaderEditorSource();
    if (!context) { closeStreamHeadersModal(); return; }
    delete state.streamHeaderOverrides[context.key];
    persist();
    closeStreamHeadersModal();
    renderMirrorsList(context.channel);
    showToast(state.lang === 'fa' ? 'هدرهای پلی‌لیست بازیابی شدند.' : 'Playlist headers restored.', 'good');
    restartSourceAfterHeaderChange(context.channel, context.sourceIndex);
  }

  // ---------------------------------------------------------------------------
  // File open
  // ---------------------------------------------------------------------------
  async function openLocalFile() {
    // Electron path
    if (window.desktopAPI && window.desktopAPI.openM3uFile) {
      try {
        const res = await window.desktopAPI.openM3uFile(getRegisteredImportExtensions('m3u'));
        if (!res || res.canceled) return;
        const name = res.name || 'Local M3U';
        const content = res.content || '';
        if (!content.trim()) {
          showToast('Empty file', 'error');
          return;
        }
        if (!(await parseM3uAsync(content)).length) {
          showToast(t('invalidPlaylistFile'), 'error');
          return;
        }
        const id = 'local_' + hashKey((res.filePath || name) + '|' + Date.now());
        const src = { id, name, url: '', content, _local: true };
        addLocalSource(src);
        renderPacks();
        await selectPack(id);
      } catch (err) {
        console.error(err);
        showToast(String(err && err.message ? err.message : err), 'error');
      }
      return;
    }

    // Browser fallback (standalone HTML)
    try {
      const input = document.createElement('input');
      input.type = 'file';
      input.accept = getRegisteredImportExtensions('m3u').map(ext => '.' + ext).join(',') + ',text/plain';
      input.onchange = async () => {
        const file = input.files && input.files[0];
        if (!file) return;
        const content = await file.text();
        if (!content.trim()) { showToast('Empty file', 'error'); return; }
        if (!(await parseM3uAsync(content)).length) { showToast(t('invalidPlaylistFile'), 'error'); return; }
        const name = file.name || 'Local M3U';
        const id = 'local_' + hashKey(name + '|' + Date.now());
        const src = { id, name, url: '', content, _local: true };
        addLocalSource(src);
        renderPacks();
        await selectPack(id);
      };
      input.click();
    } catch (err) {
      console.error(err);
      showToast(String(err && err.message ? err.message : err), 'error');
    }
  }

  // ---------------------------------------------------------------------------
  // Misc actions
  // ---------------------------------------------------------------------------
  async function copyCurrentLink() {
    const ch = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
    if (!ch || !ch.sources || !ch.sources.length) { showToast(t('noLink'), 'error'); return; }
    if (refuseIfLocked(ch)) return;
    const src = ch.sources[state.playing.sourceIndex] || ch.sources[0];
    const url = src.url;
    try {
      await navigator.clipboard.writeText(url);
      showToast(t('linkCopied'), 'good');
    } catch (_) {
      // fallback
      const ta = document.createElement('textarea');
      ta.value = url;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      try { document.execCommand('copy'); showToast(t('linkCopied'), 'good'); }
      catch { showToast(t('noLink'), 'error'); }
      document.body.removeChild(ta);
    }
  }

  async function openCurrentExternal() {
    const ch = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
    if (!ch || !ch.sources || !ch.sources.length) { showToast(t('noLink'), 'error'); return; }
    if (refuseIfLocked(ch)) return;
    const src = ch.sources[state.playing.sourceIndex] || ch.sources[0];
    if (window.desktopAPI && window.desktopAPI.openExternal) {
      await window.desktopAPI.openExternal(src.url);
    } else {
      window.open(src.url, '_blank');
    }
  }

  async function toggleFullscreen() {
    // The engine can change while the player is full screen, so leave by the way it was entered.
    if (document.fullscreenElement) {
      try { await document.exitFullscreen(); } catch (_) { /* noop */ }
      return;
    }
    if (state.playing.activeEngine !== 'libvlc' && document.body.classList.contains('evp-player-fullscreen') && window.desktopAPI && window.desktopAPI.exitLibVlcFullscreen) {
      await window.desktopAPI.exitLibVlcFullscreen(activeLibVlcAttemptId);
      return;
    }
    // libVLC renders in a native child window; use its layout-aware fullscreen API.
    if (state.playing.activeEngine === 'libvlc' && window.desktopAPI && window.desktopAPI.toggleLibVlcPageFullscreen) {
      const attemptId = activeLibVlcAttemptId;
      const result = await window.desktopAPI.toggleLibVlcPageFullscreen(attemptId);
      if (attemptId !== activeLibVlcAttemptId) return;
      if (!result || !result.ok) showToast(state.lang === 'fa' ? 'تغییر حالت تمام‌صفحهٔ libVLC ناموفق بود.' : 'Could not update libVLC fullscreen.', 'error');
      return;
    }
    // Try video fullscreen first (better UX for playback)
    const wrap = document.getElementById('playerVideoWrap');
    try {
      if (wrap.requestFullscreen) await wrap.requestFullscreen();
      else if (el.video.requestFullscreen) await el.video.requestFullscreen();
    } catch (_) {
      if (window.desktopAPI && window.desktopAPI.toggleFullscreen) window.desktopAPI.toggleFullscreen();
    }
  }

  async function togglePiP() {
    if (state.playing.activeEngine === 'libvlc') {
      showToast(state.lang === 'fa' ? 'تصویر در تصویر برای موتور libVLC در این نسخه در دسترس نیست.' : 'Picture-in-Picture is not available for libVLC yet.', 'warn');
      return;
    }
    try {
      if (document.pictureInPictureElement) {
        await document.exitPictureInPicture();
      } else if (document.pictureInPictureEnabled && !el.video.disablePictureInPicture) {
        await el.video.requestPictureInPicture();
      } else {
        showToast('Picture-in-Picture not available');
      }
    } catch (err) {
      console.warn('PiP failed', err);
      showToast('Picture-in-Picture failed', 'error');
    }
  }

  // ---------------------------------------------------------------------------
  // Settings / extra features
  // ---------------------------------------------------------------------------
  let settingsRenderGeneration = 0;

  function showSettings() {
    state.packLoadGeneration++;
    state.loading = false;
    state.refreshing = false;
    if (state.playlistSync) state.playlistSync = { ...state.playlistSync, refreshing: false };
    state.nav = 'settings';
    const generation = ++settingsRenderGeneration;
    renderNav();
    if (el.mainContent) el.mainContent.style.display = 'none';
    if (el.settingsView) {
      el.settingsView.style.display = 'block';
      el.settingsView.setAttribute('aria-busy', 'true');
    }
    el.pageTitle.textContent = t('settings');
    el.pageSubtitle.textContent = t('officialRepo');

    // Do not synchronously walk the user's saved per-channel preferences here:
    // let Chromium paint the already-present settings shell and active panel
    // first. A second frame gives the visible shell a paint opportunity before
    // controls and optional summaries are synchronized.
    requestAnimationFrame(() => requestAnimationFrame(() => {
      if (generation !== settingsRenderGeneration || state.nav !== 'settings' || !el.settingsView || el.settingsView.style.display === 'none') return;
      try {
        applySettingsToUI();
        renderSettings({ applyControls: false, includeDetails: false });
      } catch (error) {
        logEvent('warn', 'Settings controls could not be synchronized: ' + String(error && error.message || error).slice(0, 160));
      }
      const renderDetails = () => {
        if (generation !== settingsRenderGeneration || state.nav !== 'settings' || !el.settingsView || el.settingsView.style.display === 'none') return;
        try { renderSettings({ applyControls: false }); }
        catch (error) { logEvent('warn', 'Settings details could not be rendered: ' + String(error && error.message || error).slice(0, 160)); }
        el.settingsView.removeAttribute('aria-busy');
      };
      if (typeof window.requestIdleCallback === 'function') window.requestIdleCallback(renderDetails, { timeout: 300 });
      else setTimeout(renderDetails, 0);
    }));
  }

  function hideSettingsShowMain() {
    if (el.settingsView) el.settingsView.style.display = 'none';
    if (el.mainContent) el.mainContent.style.display = '';
  }

  function renderSettings(options = {}) {
    if (options.applyControls !== false) applySettingsToUI();
    updateEmbeddedEngineStatus({ available: libVlcAvailable, bundled: libVlcRuntimeBundled, reason: libVlcStatusReason });
    if (el.settingsAppVersion) el.settingsAppVersion.textContent = 'v' + (window._appVersion || '—');
    if (el.settingLastSync) {
      const meta = formatBuildMetaShort(state.buildMeta);
      el.settingLastSync.textContent = meta || (state.lang === 'fa' ? 'نامشخص' : 'Unknown');
    }
    renderPlaylistSyncStatus();
    updateUpdateUI();
    if (options.includeDetails === false) return;
    renderCustomSourcesList();
    renderImportAdapterManifests();
    renderHiddenChannelsList();
    renderConfirmedEpgMappings();
    renderDiagLog();
    try { renderProfilesUi(); renderKeywordAlertsUi(); renderParentalStatus(); renderRemindersList(); } catch(_) {}
  }

  function renderHiddenChannelsList() {
    if (!el.hiddenChannelsList) return;
    const keys = Object.keys(state.hiddenChannels || {}).filter(k => state.hiddenChannels[k]);
    if (!keys.length) {
      el.hiddenChannelsList.innerHTML = `<div class="muted-note">${escapeHtml(state.lang === 'fa' ? 'کانال پنهانی وجود ندارد.' : 'No hidden channels.')}</div>`;
      return;
    }
    // We may not have names for all hidden keys; try to resolve from current channels/favorites/recent
    const nameFor = (key) => {
      const c = (state.channels || []).find(x => x.key === key);
      if (c) return c.name;
      const f = state.favorites[key];
      if (f) return f.name;
      const r = (state.recent || []).find(x => x.key === key);
      if (r) return r.name;
      return key;
    };
    el.hiddenChannelsList.innerHTML = keys.slice(0, 200).map(key => `
      <div class="hidden-item-row">
        <div class="hidden-item-name" title="${escapeHtml(key)}">${escapeHtml(nameFor(key))}</div>
        <div class="hidden-item-actions">
          <button class="btn-secondary btn-small" data-unhide-key="${escapeHtml(key)}">${escapeHtml(state.lang==='fa'?'نمایش':'Unhide')}</button>
        </div>
      </div>
    `).join('');
    el.hiddenChannelsList.querySelectorAll('[data-unhide-key]').forEach(btn => {
      btn.addEventListener('click', () => {
        const key = btn.getAttribute('data-unhide-key');
        delete state.hiddenChannels[key];
        persist();
        renderHiddenChannelsList();
        applyFilter();
        renderChannelList();
      });
    });
  }

  function renderCustomSourcesList() {
    if (!el.customSourcesList) return;
    const items = state.customSources || [];
    if (el.customSourcesCount) el.customSourcesCount.textContent = String(items.length);
    if (!items.length) {
      el.customSourcesList.innerHTML = `<div class="muted-note">${escapeHtml(t('noCustomSources'))}</div>`;
      return;
    }
    el.customSourcesList.innerHTML = items.map((src, idx) => `
      <div class="custom-source-row">
        <div class="custom-source-main">
          <div class="custom-source-name">${escapeHtml(src.name || t('customSource'))}</div>
          <div class="custom-source-url">${escapeHtml(src._local ? (t('fileLoaded')) : (src.url || ''))}</div>
        </div>
        <div class="hidden-item-actions">
          <button class="btn-secondary btn-small" data-rename-source="${escapeHtml(src.id)}">${escapeHtml(state.lang==='fa'?'نام':'Rename')}</button>
          <button class="btn-secondary btn-small" data-up-source="${idx}" ${idx===0?'disabled':''}>↑</button>
          <button class="btn-secondary btn-small" data-down-source="${idx}" ${idx===items.length-1?'disabled':''}>↓</button>
          <button class="btn-secondary btn-small" data-delete-source="${escapeHtml(src.id)}">${escapeHtml(t('deleteSource'))}</button>
        </div>
      </div>
    `).join('');

    el.customSourcesList.querySelectorAll('[data-delete-source]').forEach(btn => {
      btn.addEventListener('click', () => {
        const id = btn.getAttribute('data-delete-source');
        state.customSources = (state.customSources || []).filter(s => s.id !== id);
        if (state.activePackId === id) state.activePackId = 'full';
        persist();
        renderPacks();
        renderCustomSourcesList();
        logEvent('info', 'Custom source deleted: ' + id);
      });
    });
    el.customSourcesList.querySelectorAll('[data-rename-source]').forEach(btn => {
      btn.addEventListener('click', async () => {
        const id = btn.getAttribute('data-rename-source');
        const src = (state.customSources || []).find(s => s.id === id);
        if (!src) return;
        const next = await promptText(state.lang === 'fa' ? 'نام جدید منبع:' : 'New source name:', src.name || '');
        if (next === null) return;
        src.name = String(next).trim() || src.name || 'Custom';
        persist(); renderPacks(); renderCustomSourcesList();
      });
    });
    el.customSourcesList.querySelectorAll('[data-up-source]').forEach(btn => {
      btn.addEventListener('click', () => {
        const i = Number(btn.getAttribute('data-up-source'));
        if (i > 0 && state.customSources[i-1] && state.customSources[i]) {
          const t = state.customSources[i-1]; state.customSources[i-1] = state.customSources[i]; state.customSources[i] = t;
          persist(); renderPacks(); renderCustomSourcesList();
        }
      });
    });
    el.customSourcesList.querySelectorAll('[data-down-source]').forEach(btn => {
      btn.addEventListener('click', () => {
        const i = Number(btn.getAttribute('data-down-source'));
        if (i >= 0 && state.customSources[i+1] && state.customSources[i]) {
          const t = state.customSources[i+1]; state.customSources[i+1] = state.customSources[i]; state.customSources[i] = t;
          persist(); renderPacks(); renderCustomSourcesList();
        }
      });
    });
  }

  function renderImportAdapterManifests() {
    const list = document.getElementById('importAdapterManifestList');
    const count = document.getElementById('importAdapterCount');
    if (!list) return;
    const manifests = (state.settings && state.settings.importAdapterManifests) || [];
    if (count) count.textContent = String(manifests.length);
    list.replaceChildren();
    if (!manifests.length) {
      const empty = document.createElement('div');
      empty.className = 'muted-note';
      empty.textContent = t('adapterManifestEmpty');
      list.appendChild(empty);
      return;
    }
    for (const manifest of manifests) {
      const row = document.createElement('div');
      row.className = 'custom-source-row';
      const main = document.createElement('div');
      main.className = 'custom-source-main';
      const title = document.createElement('div');
      title.className = 'custom-source-name';
      title.textContent = manifest.name;
      const details = document.createElement('div');
      details.className = 'custom-source-url';
      details.textContent = `${manifest.id} · ${manifest.parser.toUpperCase()} · ${manifest.extensions.map(ext => '.' + ext).join(', ')}`;
      main.append(title, details);
      const actions = document.createElement('div');
      actions.className = 'hidden-item-actions';
      const remove = document.createElement('button');
      remove.type = 'button';
      remove.className = 'btn-secondary btn-small';
      remove.textContent = state.lang === 'fa' ? 'حذف' : 'Remove';
      remove.addEventListener('click', () => {
        state.settings.importAdapterManifests = manifests.filter(item => item.id !== manifest.id);
        persist();
        renderImportAdapterManifests();
      });
      actions.appendChild(remove);
      row.append(main, actions);
      list.appendChild(row);
    }
  }

  function getRegisteredImportExtensions(parser) {
    const defaults = parser === 'm3u' ? ['m3u', 'm3u8', 'txt'] : ['xml', 'xmltv', 'gz'];
    const extensions = new Set(defaults);
    for (const manifest of (state.settings && state.settings.importAdapterManifests) || []) {
      if (manifest.parser === parser) for (const ext of manifest.extensions) extensions.add(ext);
    }
    return [...extensions].slice(0, 20);
  }

  async function importAdapterManifestFile(file) {
    try {
      if (!file || !/\.json$/i.test(file.name || '') || file.size > 32 * 1024) throw new Error('Invalid manifest file');
      const manifest = window.ImportAdapterAPI.validateManifest(JSON.parse(await file.text()));
      const manifests = (state.settings.importAdapterManifests || []).slice();
      if (manifests.length >= 20) throw new Error('Manifest limit reached');
      if (manifests.some(item => item.id === manifest.id)) throw new Error('Duplicate manifest ID');
      const summary = `${manifest.name} · ${manifest.parser.toUpperCase()} · ${manifest.extensions.map(ext => '.' + ext).join(', ')}`;
      if (!window.confirm((state.lang === 'fa' ? 'این تنظیم فقط از parser داخلی استفاده می‌کند و هیچ کدی اجرا نمی‌شود. ثبت شود؟\n' : 'This data-only profile uses a built-in parser and executes no code. Register it?\n') + summary)) return;
      state.settings.importAdapterManifests = [...manifests, manifest];
      persist();
      renderImportAdapterManifests();
      showToast(t('adapterManifestAdded'), 'good');
    } catch (error) {
      const duplicate = /Duplicate manifest ID/.test(String(error && error.message));
      showToast(duplicate ? t('adapterManifestExists') : t('adapterManifestInvalid'), 'error');
    }
  }

  function applySort(list) {
    const sortBy = state.sortBy || 'default';
    const arr = list.slice();
    const byName = (a,b) => (a.name||'').localeCompare(b.name||'', state.lang === 'fa' ? 'fa' : 'en');
    const qRank = (q) => { const v=String(q||'').toUpperCase(); if(v==='4K'||v==='UHD') return 4; if(v==='FHD'||v==='1080P') return 3; if(v==='HD'||v==='720P') return 2; if(v==='SD') return 1; return 0; };
    if (sortBy === 'name') arr.sort(byName);
    else if (sortBy === 'group') arr.sort((a,b) => (a.group||'').localeCompare(b.group||'', state.lang==='fa'?'fa':'en') || byName(a,b));
    else if (sortBy === 'quality') arr.sort((a,b) => qRank(b.quality) - qRank(a.quality) || byName(a,b));
    else if (sortBy === 'default' && state.nav === 'home' && state.settings.smartRecommendations !== false) {
      // Personalization is entirely local: favorites and recent playback only.
      const recentRank = new Map((state.recent || []).map((item, index) => [item.key, index]));
      const hour = String(new Date().getHours());
      const score = ch => (state.favorites && state.favorites[ch.key] ? 100 : 0) +
        (recentRank.has(ch.key) ? Math.max(1, 60 - recentRank.get(ch.key)) : 0) +
        Math.min(40, (Number(state.watchHabits && state.watchHabits[ch.key] && state.watchHabits[ch.key][hour]) || 0) * 8);
      arr.sort((a,b) => score(b) - score(a) || (a.sortOrder ?? 0) - (b.sortOrder ?? 0));
    }
    const pinned = state.pinnedChannels || {};
    if (Object.keys(pinned).length) arr.sort((a,b) => (pinned[b.key] ? 1 : 0) - (pinned[a.key] ? 1 : 0));
    return arr;
  }

  function channelDisplayName(ch) {
    if (!ch) return '';
    const rn = state.channelRenames && state.channelRenames[ch.key];
    return (rn && String(rn).trim()) ? String(rn).trim() : (ch.name || '');
  }
  function isGeoBlocked(ch) {
    if (!ch) return false;
    // The builder publishes structured x-geo hints; fall back to the name marker
    // used by public lists; a manual mirror test can also find HTTP 451.
    if (ch.geoBlocked === true) return true;
    if (/\bgeo[\s_-]?block/i.test(`${ch.name || ''} ${ch.group || ''}`)) return true;
    const h = state.channelHealth && state.channelHealth[ch.key];
    return !!(h && Array.isArray(h.mirrors) && h.mirrors.length && h.mirrors.every(mirror => mirror.code === 451));
  }
  function isNot24x7(ch) {
    if (!ch) return false;
    if (ch.not24x7 === true) return true;
    return /\[\s*not\s*24\s*\/?\s*7\s*\]/i.test(`${ch.name || ''}`);
  }
  function isDrmFlagged(ch) {
    return !!(ch && (ch.drmFlag === true || ch.drm === true));
  }
  function isChannelLocked(ch) {
    if (!ch) return false;
    if (state.lockedChannels && state.lockedChannels[ch.key]) return true;
    if (state.lockedGroups && state.lockedGroups[ch.group || '']) return true;
    return false;
  }
  function isParentalLocked(ch) {
    if (!state.settings || !state.settings.parentalEnabled) return false;
    if (state.parentalUnlocked) return false;
    return isChannelLocked(ch);
  }
  // While a PIN lock is active, the controls that would remove it need the PIN too.
  function isParentalControlLocked() {
    return !!(state.settings && state.settings.parentalEnabled && state.parentalPinHash && state.parentalPinSalt && !state.parentalUnlocked);
  }
  function refuseIfLocked(channel) {
    if (!isParentalLocked(channel)) return false;
    showToast(state.lang === 'fa' ? 'این کانال قفل است. ابتدا PIN را وارد کنید.' : 'Channel is locked. Unlock with PIN in Settings.', 'error');
    return true;
  }
  function showParentalPinRequired() {
    showToast(state.lang === 'fa' ? 'ابتدا در تنظیمات والدین، PIN فعلی را وارد و قفل را باز کنید.' : 'Unlock with the current PIN in parental settings first.', 'error');
  }
  function channelHasEpg(ch) {
    if (!ch) return false;
    if (!state.epg || !state.epg.loaded) return false;
    return !!getNowNextForChannel(ch);
  }

  function isRadioChannel(ch) {
    if (!ch) return false;
    const hay = ((ch.group||'') + ' ' + (ch.name||'') + ' ' + (ch.tvgId||'') + ' ' + (ch.logoUrl||'')).toLowerCase();
    return /(\bradio\b|رادیو|راديو|\baudio\b|music|موسیقی|موزیک|آهنگ|اهنگ|پادکست|podcast)/i.test(hay);
  }

  function applyFilter() {
    const q = normalizeSearchText(state.search);
    const rawQ = normalizeText(state.search);
    const group = state.activeGroup;
    // A saved country or quality that this list does not have would leave it empty while the menu says "All".
    const country = state.channels.some(ch => String(ch.country || '').toLowerCase() === state.countryFilter) ? state.countryFilter : '__all__';
    const quality = state.channels.some(ch => String(ch.quality || '').toUpperCase() === state.qualityFilter) ? state.qualityFilter : '__all__';
    let list = state.channels;

    if (!state.settings.showHidden) {
      list = list.filter(ch => !state.hiddenChannels[ch.key]);
    }

    if (state.settings.kidsMode) {
      // Simple kids mode: hide channels/groups explicitly locked as adult; if no explicit locks, keep "kids/child/cartoon" groups and channels tagged as such.
      const kidsRe = /(kid|child|children|cartoon|animation|junior|baby|کودک|کارتون|انیمیشن)/i;
      const hasExplicitLocks = Object.keys(state.lockedGroups||{}).length > 0 || Object.keys(state.lockedChannels||{}).length > 0;
      if (hasExplicitLocks) {
        list = list.filter(ch => !isChannelLocked(ch));
      } else {
        list = list.filter(ch => kidsRe.test(String(ch.group||'')) || kidsRe.test(String(ch.name||'')));
      }
    } else if (state.settings.parentalEnabled && !state.parentalUnlocked) {
      // Keep locked items visible in list but mark as locked; optionally hide? Android hides/locks. We'll hide locked from playback but keep visible with badge.
    }

    if (group && group === '__radio__') {
      list = list.filter(ch => isRadioChannel(ch));
    } else if (group && group !== '__all__') {
      list = list.filter(ch => (ch.group || 'Other') === group);
    }
    if (country && country !== '__all__') {
      list = list.filter(ch => String(ch.country || '').toLowerCase() === String(country).toLowerCase());
    }
    if (quality && quality !== '__all__') {
      list = list.filter(ch => String(ch.quality || '').toLowerCase() === String(quality).toLowerCase());
    }
    if (state.settings.onlyWithBackup) {
      list = list.filter(ch => Array.isArray(ch.sources) && ch.sources.length > 1);
    }
    if (state.settings.onlyWithEpg) {
      // if EPG not loaded, don't hide everything; keep list but mark unavailable
      if (state.epg && state.epg.loaded) list = list.filter(ch => channelHasEpg(ch));
    }
    if (state.settings.hideGeoBlocked) {
      list = list.filter(ch => !isGeoBlocked(ch));
    }
    if (state.favoritesOnly) {
      list = list.filter(ch => !!state.favorites[ch.key]);
    }

    if (q) {
      list = list.filter(ch => {
        const number = ch.number !== null && ch.number !== undefined && Number.isFinite(Number(ch.number)) ? String(ch.number) : (Number.isFinite(ch.sortOrder) ? String(ch.sortOrder + 1) : String((state.channels || []).indexOf(ch) + 1));
        const hayText = [channelDisplayName(ch), ch.name, ch.tvgName, ch.group, ch.tvgId, ch.originalTvgId, ch.country, ch.language, ch.quality, number].filter(Boolean).join(' ');
        const hay = normalizeSearchText(hayText);
        return matchesFuzzySearch(q, hay) || matchesFuzzySearch(rawQ, normalizeText(hayText)) || semanticSearchMatches(q, hay);
      });
    }

    state.filteredChannels = applySort(list);
    try { refreshFilterOptions(); } catch (_) {}
  }

  function updateChannelInfoPanel(channel) {
    if (!el.infoGroup) return;
    if (!channel) {
      el.infoGroup.textContent = '—';
      el.infoQuality.textContent = '—';
      el.infoMirrors.textContent = '—';
      el.infoFormat.textContent = '—';
      if (el.mirrorsList) el.mirrorsList.innerHTML = '';
      renderCatchupList(null); // the previous channel's archive list must not linger
      return;
    }
    el.infoGroup.textContent = displayGroupName(channel.group) || '—';
    el.infoQuality.textContent = channel.quality || '—';
    el.infoMirrors.textContent = String((channel.sources||[]).length);
    const url = (channel.sources && channel.sources[0] && channel.sources[0].url) || '';
    el.infoFormat.textContent = isHlsUrl(url) ? 'HLS/M3U8' : (url ? 'Stream' : '—');
    renderMirrorsList(channel);
    renderEpgForChannel(channel);
    // Channels are opened often; do not ask an unreachable guide server again on every one.
    if (!state.epg.loaded && !state.epg.loading && Date.now() - (state.epg.failedAt || 0) > 5 * 60000) fetchEpg();
  }

  function getMirrorDiagnostics(channelKey, index) {
    const attempt = [...(state.playbackAttempts || [])].reverse().find(x => x.channelKey === channelKey && x.sourceIndex === index);
    const health = state.channelHealth && state.channelHealth[channelKey];
    const probe = health && Array.isArray(health.mirrors) ? health.mirrors.find(x => x.sourceIndex === index) : null;
    if (attempt && (!probe || Math.max(attempt.startedAt || 0, attempt.endedAt || 0) >= (health.checkedAt || 0))) return { kind: 'playback', ...attempt };
    return probe ? { kind: 'probe', ...probe } : null;
  }

  function getMirrorLocalPrediction(channel, index) {
    const samples = (state.playbackAttempts || []).filter(item => item.channelKey === channel.key && item.sourceIndex === index && ['playing','failed'].includes(item.status)).slice(-8);
    const successful = samples.filter(item => item.status === 'playing');
    const failureRatio = samples.length ? (samples.length - successful.length) / samples.length : null;
    const startup = successful.length ? Math.round(successful.reduce((sum,item)=>sum+(Number(item.durationMs)||0),0)/successful.length) : null;
    const bandwidth = successful.map(item=>Number(item.bandwidthBps)).filter(value=>Number.isFinite(value)&&value>0);
    const avgBandwidth = bandwidth.length ? bandwidth.reduce((a,b)=>a+b,0)/bandwidth.length : null;
    const health = state.channelHealth && state.channelHealth[channel.key];
    const manual = health && Date.now() - Number(health.checkedAt || 0) < 24*3600000 && Array.isArray(health.mirrors)
      ? health.mirrors.find(item=>item.sourceIndex===index && item.status==='ok') : null;
    const fa = state.lang === 'fa';
    const rating = samples.length < 2 ? (fa?'داده کم':'limited data')
      : (failureRatio >= 0.5 || startup >= 8000 ? (fa?'ریسک بالاتر':'higher risk')
        : (successful.length >= 2 && failureRatio < 0.25 && startup < 5000 ? (fa?'پایداری بهتر':'more stable') : (fa?'نامطمئن':'uncertain')));
    const details = [startup != null ? `${startup} ms ${fa?'شروع':'start'}` : null,
      avgBandwidth != null ? `${(avgBandwidth/1000000).toFixed(1)} Mbps` : null,
      manual ? `${Math.round(manual.latencyMs)} ms ${fa?'تأخیر دستی':'manual latency'}` : null,
      `${fa?'بافر':'buffer'} ${state.settings.buffer || 'medium'}`].filter(Boolean).join(' · ');
    return `${fa?'پیش‌بینی محلی':'Local estimate'}: ${rating} (${samples.length} ${fa?'نمونه':'samples'}${details ? ' · '+details : ''})`;
  }

  function renderMirrorsList(channel) {
    if (!el.mirrorsList) return;
    const sources = (channel && channel.sources) || [];
    if (!sources.length) { el.mirrorsList.innerHTML = ''; return; }
    el.mirrorsList.innerHTML = sources.map((source, i) => {
      const active = state.playing.channelKey === channel.key && state.playing.sourceIndex === i;
      const diag = getMirrorDiagnostics(channel.key, i);
      let status = state.lang === 'fa' ? 'هنوز تست نشده' : 'Not tested';
      let statusClass = 'unknown';
      if (diag) {
        if (diag.kind === 'playback') {
          const ms = Number.isFinite(diag.durationMs) ? `${diag.durationMs}ms` : '';
          status = diag.status === 'playing'
            ? `${state.lang==='fa'?'پخش موفق':'Playing'} ${ms}`
            : diag.status === 'trying'
              ? (state.lang==='fa'?'در حال تلاش':'Trying')
              : diag.status === 'interrupted'
                ? `${state.lang==='fa'?'متوقف شد':'Stopped'}${diag.detail ? ' · ' + diag.detail : ''} ${ms}`
                : `${state.lang==='fa'?'خطا':'Failed'}${diag.detail ? ' · ' + diag.detail : ''} ${ms}`;
          statusClass = diag.status === 'playing' ? 'ok' : (diag.status === 'trying' ? 'trying' : diag.status === 'interrupted' ? 'unknown' : 'bad');
        } else {
          status = `${diag.label || (state.lang==='fa'?'تست':'Probe')}: ${diag.status}${Number.isFinite(diag.latencyMs)?` · ${diag.latencyMs}ms`:''}`;
          statusClass = diag.kind === 'probe' && diag.status === 'ok' ? 'ok' : (diag.status === 'inconclusive' ? 'unknown' : 'bad');
        }
      }
      return `<button class="mirror-item ${active ? 'active' : ''}" data-mirror-index="${i}" title="${escapeHtml(status)}">
        <span class="mirror-num">${i+1}</span>
        <span class="mirror-copy"><span class="mirror-label">${escapeHtml(source.label || ('Mirror ' + (i+1)))}</span><span class="mirror-status ${statusClass}">${escapeHtml(status)}</span><span class="mirror-prediction">${escapeHtml(getMirrorLocalPrediction(channel, i))}</span></span>
        <span class="mirror-q">${escapeHtml(source.quality || '')}</span>
      </button>`;
    }).join('');
    el.mirrorsList.querySelectorAll('[data-mirror-index]').forEach(btn => {
      btn.addEventListener('click', () => {
        const idx = Number(btn.getAttribute('data-mirror-index'));
        playChannelByKey(channel.key, { forceSourceIndex: idx });
      });
    });
  }

  function beginPlaybackAttempt(channel, sourceIndex) {
    state.playing.startedAt = 0;
    state.playing.profile = playbackProfile(channel.key);
    const previous = (state.playbackAttempts || []).find(x => x.id === state.activePlaybackAttemptId);
    if (previous && previous.status === 'trying') {
      previous.status = 'interrupted';
      previous.detail = state.lang === 'fa' ? 'تلاش جدید' : 'superseded';
      previous.endedAt = Date.now();
      previous.durationMs = Math.max(0, Math.round(performance.now() - previous.startedPerf));
    }
    const source = (channel.sources || [])[sourceIndex] || {};
    const attempt = {
      id: `a${Date.now().toString(36)}-${++playbackAttemptCounter}`,
      channelKey: channel.key,
      sourceIndex,
      sourceLabel: cleanBackupText(source.label, 120) || `Mirror ${sourceIndex+1}`,
      status: 'trying',
      startedAt: Date.now(),
      startedPerf: performance.now(),
      bufferMode: String(state.settings.buffer || 'medium'),
      detail: '',
    };
    state.playbackAttempts.push(attempt);
    state.playbackAttempts = state.playbackAttempts.slice(-120);
    state.activePlaybackAttemptId = attempt.id;
    renderMirrorsList(channel);
    return attempt;
  }

  // Settings that only take effect when a stream starts.
  function playbackProfile(channelKey) {
    const s = state.settings;
    return [preferredPlaybackEngineForChannel(channelKey), s.buffer, s.maxQuality, s.timeshiftMode,
      s.batterySaver, s.lowData, s.weakNetworkMode, s.antiLagMode].join('|');
  }

  function finishPlaybackAttempt(status, detail = '') {
    const attempt = (state.playbackAttempts || []).find(x => x.id === state.activePlaybackAttemptId);
    if (!attempt || attempt.status !== 'trying') return;
    attempt.status = status;
    attempt.detail = cleanBackupText(detail, 100);
    attempt.endedAt = Date.now();
    attempt.durationMs = Math.max(0, Math.round(performance.now() - attempt.startedPerf));
    if (status === 'playing') {
      state.playing.startedAt = Date.now();
      const estimate = Number(hlsInstance && hlsInstance.bandwidthEstimate);
      if (Number.isFinite(estimate) && estimate > 0) attempt.bandwidthBps = Math.round(estimate);
    }
    const profileKey = `${attempt.channelKey}:${attempt.sourceIndex}`;
    const profile = state.mirrorProfiles[profileKey] || (state.mirrorProfiles[profileKey] = []);
    profile.push({ at: attempt.endedAt, status, startupMs: attempt.durationMs, bufferMode: attempt.bufferMode || 'unknown', bandwidthBps: attempt.bandwidthBps || null });
    if (profile.length > 30) profile.splice(0, profile.length - 30);
    const profileKeys = Object.keys(state.mirrorProfiles);
    if (profileKeys.length > 200) delete state.mirrorProfiles[profileKeys[0]];
    state.activePlaybackAttemptId = null;
    renderMirrorsList(getChannelByKey(attempt.channelKey));
    persist();
  }

  async function healthCheckCurrentChannel() {
    const channel = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
    if (!channel || !el.healthLog) return;
    const button = el.btnHealthCheck;
    if (button) button.disabled = true;
    const sources = Array.isArray(channel.sources) ? channel.sources : [];
    el.healthLog.innerHTML = `<div class="muted-note">${escapeHtml(state.lang === 'fa' ? 'در حال تست آینه‌ها…' : 'Testing mirrors…')}</div>`;
    try {
      const checkOne = async (source, i) => {
        const started = performance.now();
        let status = 'inconclusive', code = null;
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 2200);
        try {
          const response = await fetch(source.url, { method: 'GET', signal: controller.signal, cache: 'no-store', mode: 'cors' });
          code = response.status;
          status = response.ok ? 'ok' : 'http';
          try { if (response.body && response.body.cancel) await response.body.cancel(); } catch (_) {}
        } catch (error) {
          status = error && error.name === 'AbortError' ? 'timeout' : 'inconclusive';
        } finally { clearTimeout(timer); }
        return { sourceIndex: i, label: cleanBackupText(source.label,120) || `Mirror ${i+1}`, status, code,
          latencyMs: Math.max(0, Math.round(performance.now() - started)), checkedAt: Date.now() };
      };
      // Probe in small concurrent batches: finish much sooner than the former serial 7s-per-mirror check.
      for (let start = 0; start < sources.length; start += 5) {
        const batch = await Promise.all(sources.slice(start, start + 5).map((source, offset) => checkOne(source, start + offset)));
        batch.sort((a,b) => a.sourceIndex - b.sourceIndex);
        const results = (state._mirrorHealthResults || []).concat(batch);
        state._mirrorHealthResults = results;
        const langFa = state.lang === 'fa';
        const rows = document.createDocumentFragment();
        for (const result of results) {
          const row = document.createElement('div');
          row.classList.add('health-row', result.status === 'ok' ? 'ok' : result.status === 'inconclusive' ? 'unknown' : 'bad');
          const number = document.createElement('span');
          number.textContent = `#${result.sourceIndex + 1}`;
          const status = document.createElement('span');
          status.textContent = result.status === 'ok' ? `HTTP ${result.code} · ${langFa ? 'قابل دسترس' : 'reachable'}`
            : result.status === 'http' ? `HTTP ${result.code}`
            : result.status === 'timeout' ? (langFa ? 'پایان مهلت' : 'Timeout')
            : (langFa ? 'CORS/شبکه؛ نتیجه قطعی نیست' : 'CORS/network; inconclusive');
          const latency = document.createElement('span');
          latency.textContent = `${result.latencyMs}ms`;
          row.append(number, status, latency);
          rows.appendChild(row);
        }
        el.healthLog.replaceChildren(rows);
      }
      const results = state._mirrorHealthResults || [];
      delete state._mirrorHealthResults;
      const previous = state.channelHealth[channel.key] || {};
      state.channelHealth[channel.key] = { ...previous, checkedAt: Date.now(), mirrors: results };
      persist();
      renderMirrorsList(channel);
      const okCount = results.filter(x => x.status === 'ok').length;
      const inconclusiveCount = results.filter(x => x.status === 'inconclusive').length;
      logEvent('info', `Mirror health check: ${okCount}/${results.length} reachable; ${inconclusiveCount} inconclusive for ${channel.name || channel.key}`);
      if (results.length && okCount === 0) showToast(state.lang === 'fa'
        ? 'آینه‌ای پاسخ نداد؛ اینترنت/VPN و در دسترس بودن لینک را بررسی کنید. خطای CORS قطعی نیست.'
        : 'No mirror responded; check internet/VPN and stream availability. CORS failures are inconclusive.', 'error');
      else if (okCount > 0) showToast(state.lang === 'fa'
        ? `${okCount} آینه پاسخ داد؛ آینهٔ قابل‌دسترس را انتخاب یا پخش مجدد کنید.`
        : `${okCount} mirror(s) responded; select a reachable mirror or retry playback.`, 'good');
    } finally {
      delete state._mirrorHealthResults;
      if (button) button.disabled = false;
    }
  }

  const resourceSamples = [];
  async function sampleResourceUsage() {
    const card = document.querySelector('.resource-usage-card');
    if (!card || !card.getClientRects().length || !window.desktopAPI || !window.desktopAPI.getResourceUsage) return;
    const status = document.getElementById('resourceUsageStatus');
    try {
      const usage = await window.desktopAPI.getResourceUsage();
      if (!usage || !usage.ok) throw new Error('Resource metrics unavailable');
      const sample = { at: Date.now(), cpu: Math.max(0, Number(usage.cpuPercent) || 0), ram: Math.max(0, Number(usage.workingSetMb) || 0), playback: isPlaybackActive() };
      resourceSamples.push(sample);
      if (resourceSamples.length > 60) resourceSamples.shift();
      const cpuEl = document.getElementById('resourceCpuValue');
      const ramEl = document.getElementById('resourceRamValue');
      const processEl = document.getElementById('resourceProcessValue');
      if (cpuEl) cpuEl.textContent = `${sample.cpu.toFixed(1)}%`;
      if (ramEl) ramEl.textContent = `${sample.ram.toFixed(0)} MB`;
      if (processEl) processEl.textContent = String(usage.processCount || 0);
      for (const [id, playback] of [['resourceIdleAverage', false], ['resourcePlaybackAverage', true]]) {
        const list = resourceSamples.filter(x => x.playback === playback);
        const avg = list.length ? list.reduce((sum, x) => sum + x.cpu, 0) / list.length : null;
        const node = document.getElementById(id);
        if (node) node.textContent = avg === null ? '—' : `${avg.toFixed(1)}%`;
      }
      const chart = document.getElementById('resourceUsageChart');
      if (chart) {
        chart.replaceChildren(...resourceSamples.slice(-30).map(x => {
          const bar = document.createElement('span');
          bar.className = 'resource-chart-bar';
          bar.style.height = `${Math.max(3, Math.min(100, x.cpu))}%`;
          bar.title = `${x.cpu.toFixed(1)}% CPU · ${x.ram.toFixed(0)} MB RAM`;
          return bar;
        }));
      }
      if (status) status.textContent = state.lang === 'fa' ? 'دادهٔ زندهٔ Electron · نمونه‌برداری هر ۵ ثانیه' : 'Live Electron metrics · sampled every 5 seconds';
    } catch (error) {
      if (status) status.textContent = state.lang === 'fa' ? 'اندازه‌گیری منابع در دسترس نیست.' : 'Resource metrics unavailable.';
    }
  }

  const adaptiveState = { lastDropped: null, lastChangeAt: 0, healthySince: 0, lastResourceCheck: 0, resourcePressure: false, lowBufferSince: 0, lastAdviceAt: 0 };
  async function tuneAdaptiveQuality() {
    const hls = hlsInstance;
    const video = el.video;
    if (!hls || !video || video.paused) return;
    const hasPlaybackQuality = typeof video.getVideoPlaybackQuality === 'function';
    const canTune = !!state.settings.adaptiveQuality && hasPlaybackQuality && Array.isArray(hls.levels) && hls.levels.length > 0 && (!el.qualitySelect || el.qualitySelect.value === 'auto');
    const now = Date.now();
    if (now - adaptiveState.lastResourceCheck > 15000 && window.desktopAPI && window.desktopAPI.getResourceUsage) {
      adaptiveState.lastResourceCheck = now;
      try {
        const usage = await window.desktopAPI.getResourceUsage();
        adaptiveState.resourcePressure = !!(usage && usage.ok && ((Number(usage.cpuPercent) || 0) >= 125 || ((Number(usage.workingSetMb) || 0) >= 1800)));
      } catch (_) { adaptiveState.resourcePressure = false; }
    }
    const quality = hasPlaybackQuality ? video.getVideoPlaybackQuality() : null;
    const dropped = Number(quality && quality.droppedVideoFrames !== undefined ? quality.droppedVideoFrames : video.webkitDroppedFrameCount) || 0;
    const total = Number(quality && quality.totalVideoFrames !== undefined ? quality.totalVideoFrames : video.webkitDecodedFrameCount) || 0;
    if (adaptiveState.lastDropped === null) { adaptiveState.lastDropped = dropped; return; }
    const delta = Math.max(0, dropped - adaptiveState.lastDropped);
    adaptiveState.lastDropped = dropped;
    const current = hls.currentLevel >= 0 ? hls.currentLevel : hls.nextAutoLevel;
    const cap = canTune ? getEffectiveMaxQualityHeight() : 0;
    let highestAllowed = Array.isArray(hls.levels) && hls.levels.length ? hls.levels.length - 1 : 0;
    if (cap) {
      highestAllowed = 0;
      for (let i = 0; i < hls.levels.length; i++) if (Number(hls.levels[i].height || 0) <= cap) highestAllowed = i;
    }
    const framePressure = delta >= 8 || (adaptiveState.resourcePressure && delta >= 3);
    const bufferedAhead = (() => { try { return video.buffered.length ? Math.max(0, video.buffered.end(video.buffered.length - 1) - video.currentTime) : 0; } catch (_) { return 0; } })();
    const lowBuffer = !video.paused && ((bufferedAhead > 0 && bufferedAhead < 1.8) || (bufferedAhead === 0 && video.readyState < 3));
    if (lowBuffer) { if (!adaptiveState.lowBufferSince) adaptiveState.lowBufferSince = now; }
    else adaptiveState.lowBufferSince = 0;
    const sustainedLowBuffer = lowBuffer && now - adaptiveState.lowBufferSince >= 5000;
    if ((framePressure || sustainedLowBuffer) && now - adaptiveState.lastAdviceAt > 90000) {
      adaptiveState.lastAdviceAt = now;
      const advice = adaptiveState.resourcePressure
        ? (state.lang === 'fa' ? 'افت کیفیت دیده شد؛ مصرف CPU/RAM بالاست. برنامه‌های سنگین را ببندید یا کیفیت را کم کنید.' : 'Playback quality is degrading and CPU/RAM pressure is high. Close heavy apps or lower quality.')
        : (state.lang === 'fa'
          ? (canTune ? 'بافر/افت فریم غیرعادی است؛ اگر کاهش خودکار کیفیت کافی نبود، آینهٔ دیگری را امتحان کنید.' : 'بافر/افت فریم غیرعادی است؛ کیفیت Auto یا پایین‌تر را انتخاب کنید و در صورت تکرار آینه را عوض کنید.')
          : (canTune ? 'Buffering or dropped frames detected. If automatic quality reduction is not enough, try another mirror.' : 'Buffering or dropped frames detected. Switch to Auto or lower quality, then try another mirror if it continues.'));
      showToast(advice, 'warn');
      logEvent('warn', `Early playback degradation warning: buffer=${bufferedAhead.toFixed(1)}s, droppedDelta=${delta}, resourcePressure=${adaptiveState.resourcePressure}`);
    }
    if (!canTune) return;
    // Move only the ceiling: setting a level would switch off hls.js's own automatic quality for good.
    if (framePressure && current > 0 && now - adaptiveState.lastChangeAt > 15000) {
      hls.autoLevelCapping = current - 1;
      adaptiveState.lastChangeAt = now;
      adaptiveState.healthySince = 0;
      logEvent('warn', `Adaptive quality lowered after ${delta} dropped frames.`);
    } else if (total > 0 && delta <= 1 && now - adaptiveState.lastChangeAt > 60000) {
      if (!adaptiveState.healthySince) adaptiveState.healthySince = now;
      const ceiling = hls.autoLevelCapping;
      if (ceiling >= 0 && ceiling < highestAllowed && now - adaptiveState.healthySince > 60000) {
        hls.autoLevelCapping = ceiling + 1;
        adaptiveState.lastChangeAt = now;
        adaptiveState.healthySince = now;
        logEvent('info', 'Adaptive quality cautiously raised after stable playback.');
      }
    } else if (delta > 1) adaptiveState.healthySince = 0;
  }

  function initializeOnboarding() {
    const modal = document.getElementById('onboardingModal');
    const packSelect = document.getElementById('onboardingPlaylist');
    const langSelect = document.getElementById('onboardingLanguage');
    const saveMode = document.getElementById('onboardingResourceSaver');
    if (!modal || state.onboardingComplete) return;
    if (langSelect) langSelect.value = state.lang;
    if (packSelect) {
      packSelect.innerHTML = getAllPacks().map(pack => `<option value="${escapeHtml(pack.id)}">${escapeHtml(state.lang === 'fa' ? pack.titleFa : pack.titleEn)}</option>`).join('');
      packSelect.value = state.activePackId;
    }
    const finish = async (skip) => {
      if (!skip) {
        const language = langSelect && langSelect.value;
        if (language === 'fa' || language === 'en') state.lang = language;
        if (packSelect && getAllPacks().some(pack => pack.id === packSelect.value)) state.activePackId = packSelect.value;
        if (saveMode) {
          state.settings.batterySaver = !!saveMode.checked;
          if (saveMode.checked) state.settings.maxQuality = '720';
        }
      }
      state.onboardingComplete = true;
      modal.setAttribute('aria-hidden', 'true');
      modal.style.display = 'none';
      applyLanguage(); applySettingsToUI(); persist();
      renderPacks();
      await loadAndShowActivePack(true);
    };
    const start = document.getElementById('btnOnboardingStart');
    const skip = document.getElementById('btnOnboardingSkip');
    if (start) start.onclick = () => finish(false);
    if (skip) skip.onclick = () => finish(true);
    modal.style.display = 'flex';
    modal.setAttribute('aria-hidden', 'false');
  }

  function compareVersions(a, b) {
    // returns 1 if a>b, -1 if a<b, 0 equal. Accepts "1.2.3" / "desktop-v1.2.3"
    const pa = String(a || '').replace(/^desktop-v/i,'').replace(/^v/i,'').split('.').map(n => parseInt(n,10) || 0);
    const pb = String(b || '').replace(/^desktop-v/i,'').replace(/^v/i,'').split('.').map(n => parseInt(n,10) || 0);
    const len = Math.max(pa.length, pb.length, 3);
    for (let i = 0; i < len; i++) {
      const da = pa[i] || 0, db = pb[i] || 0;
      if (da > db) return 1;
      if (da < db) return -1;
    }
    return 0;
  }

  async function checkForUpdate() {
    if (!el.updateStatus) return;
    el.updateStatus.textContent = t('checkingUpdate');
    if (el.updateLatest) el.updateLatest.textContent = '';
    try {
      const res = await fetch('https://api.github.com/repos/4kings6114/IPTV/releases?per_page=100', {
        headers: { 'Accept': 'application/vnd.github+json' },
        cache: 'no-store'
      });
      if (!res.ok) throw new Error('HTTP ' + res.status);
      const releases = await res.json();
      const desktopReleases = (Array.isArray(releases) ? releases : [])
        .filter(r => r && typeof r.tag_name === 'string' && /^desktop-v\d/i.test(r.tag_name) && !r.draft && !r.prerelease);
      desktopReleases.sort((a,b) => compareVersions(b.tag_name, a.tag_name));
      const latest = desktopReleases[0] || null;
      if (!latest) throw new Error('No desktop release found');

      const tag = latest.tag_name || '';
      const url = latest.html_url || 'https://github.com/4kings6114/IPTV/releases';
      const name = latest.name || tag;
      const assets = Array.isArray(latest.assets) ? latest.assets : [];
      const version = tag.replace(/^desktop-v/i, '');
      const expectedInstaller = `4KingsTV-Desktop-${version}-Setup.exe`;
      const setup = assets.find(a => a && a.name === expectedInstaller);
      const checksums = assets.find(a => a && a.name === 'SHA256SUMS.txt');
      const downloadUrl = setup ? setup.browser_download_url : url;
      const checksumUrl = checksums ? checksums.browser_download_url : '';
      state.updateInfo = { tag, version, url, name, downloadUrl, checksumUrl, verifiedDownloadAvailable: !!(setup && checksums) };

      const current = String(window._appVersion || '1.4.0');
      const cmp = compareVersions(tag, current);
      if (cmp > 0) {
        el.updateStatus.textContent = t('updateAvailable') + ': ' + tag;
      } else {
        el.updateStatus.textContent = t('updateUpToDate') + ' (' + (current.startsWith('v') ? current : 'v' + current) + ')';
      }
      if (el.updateLatest) el.updateLatest.textContent = name || tag;
      if (cmp > 0 && state._lastUpdateNoticeTag !== tag) {
        state._lastUpdateNoticeTag = tag;
        showToast(state.lang === 'fa' ? `نسخهٔ تازه آماده است: ${tag} — برای جزئیات به بخش به‌روزرسانی بروید.` : `A new version is ready: ${tag}. Open Updates for details.`, 'notice-update');
      }
      if (el.btnOpenUpdate) {
        el.btnOpenUpdate.style.display = 'inline-flex';
        el.btnOpenUpdate.disabled = cmp <= 0;
      }
    } catch (e) {
      console.warn('update check failed', e);
      logEvent('error', 'Update check failed: ' + (e && e.message ? e.message : e));
      el.updateStatus.textContent = t('updateFailed');
      if (el.btnOpenUpdate) el.btnOpenUpdate.style.display = 'inline-flex';
    }
  }

  async function downloadAndInstallUpdate() {
    const update = state.updateInfo;
    if (!update || !update.verifiedDownloadAvailable || !window.desktopAPI || !window.desktopAPI.downloadVerifiedUpdate) return;
    const progressEl = document.getElementById('updateDownloadProgress');
    if (progressEl) { progressEl.hidden = false; progressEl.value = 0; }
    if (el.btnOpenUpdate) el.btnOpenUpdate.disabled = true;
    if (el.updateStatus) el.updateStatus.textContent = t('downloadingUpdate');
    let removeProgressListener = () => {};
    try {
      if (window.desktopAPI.onUpdateDownloadProgress) {
        removeProgressListener = window.desktopAPI.onUpdateDownloadProgress(({ received, total }) => {
          if (progressEl && total > 0) progressEl.value = Math.min(100, Math.round(received * 100 / total));
          if (el.updateStatus && total > 0) {
            el.updateStatus.textContent = `${t('downloadingUpdate')} ${Math.round(received * 100 / total)}%`;
          }
        });
      }
      const result = await window.desktopAPI.downloadVerifiedUpdate({
        version: update.version,
        installerUrl: update.downloadUrl,
        checksumUrl: update.checksumUrl,
      });
      if (!result || !result.ok) throw new Error((result && result.error) || 'Verified update failed');
      if (el.updateStatus) {
        el.updateStatus.textContent = result.cancelled
          ? t('updateVerified')
          : (state.lang === 'fa' ? 'نصب‌کنندهٔ تأییدشده اجرا شد؛ پس از نصب برنامه را دوباره باز کنید.' : 'Verified installer launched; reopen the app after installation.');
      }
      if (progressEl) progressEl.value = 100;
    } catch (error) {
      if (el.updateStatus) el.updateStatus.textContent = `${t('updateFailed')} ${String(error && error.message || error)}`;
      logEvent('error', 'Verified update failed: ' + String(error && error.message || error));
    } finally {
      removeProgressListener();
      if (el.btnOpenUpdate) el.btnOpenUpdate.disabled = false;
    }
  }

  function updateUpdateUI() {
    if (el.settingsAppVersion) el.settingsAppVersion.textContent = 'v' + (window._appVersion || '—');
    if (el.updateStatus && !state.updateInfo) {
      const base = (state.lang === 'fa' ? 'نسخه فعلی: ' : 'Current version: ') + 'v' + (window._appVersion || '—');
      el.updateStatus.textContent = base;
      fetchDataVersion().then((dv) => {
        if (dv && el.updateStatus && !state.updateInfo) {
          const extra = (state.lang === 'fa' ? ' · نسخه داده: ' : ' · data: ') +
            (dv.archive || '') + (dv.commit ? ' · rev ' + String(dv.commit).slice(0, 7) : '');
          el.updateStatus.textContent = base + extra;
        }
      }).catch(() => {});
    }
  }

  let dataVersionCache = { at: 0, value: null };
  async function fetchDataVersion() {
    // Settings is redrawn often; one answer is good for ten minutes.
    if (dataVersionCache.value && Date.now() - dataVersionCache.at < 10 * 60000) return dataVersionCache.value;
    const candidates = [PAGES_BASE + 'playlist-version.json', RAW_BASE + 'playlist-version.json'];
    for (const url of candidates) {
      try {
        const text = await fetchText(url, 12000);
        const j = JSON.parse(text);
        if (j && typeof j === 'object') {
          dataVersionCache = { at: Date.now(), value: {
            archive: j.archive || '',
            commit: j.commit || '',
            generatedAt: j.generated_at || '',
          } };
          return dataVersionCache.value;
        }
      } catch (_) { /* try next */ }
    }
    return null;
  }

  function buildBackupPayload(includeHistory = false) {
    const profileData = JSON.parse(JSON.stringify(state.profileData || {}));
    for (const snapshot of Object.values(profileData)) {
      if (snapshot && typeof snapshot === 'object') {
        delete snapshot.recent;
        delete snapshot.watchHabits;
      }
    }
    return {
      schema: 2,
      app: '4KingsTV-Desktop',
      appVersion: window._appVersion || '',
      exportedAt: new Date().toISOString(),
      lang: state.lang,
      activePackId: state.activePackId,
      settings: state.settings,
      sortBy: state.sortBy,
      favoritesOnly: !!state.favoritesOnly,
      volume: Number(el.volumeRange.value),
      favorites: state.favorites,
      epgMappings: state.epgMappings || {},
      ...(includeHistory ? { recent: state.recent, watchHabits: state.watchHabits || {} } : {}),
      customSources: state.customSources,
      lastPlayed: state.lastPlayed,
      audioOnly: !!state.audioOnly,
      hiddenChannels: state.hiddenChannels,
      channelRenames: state.channelRenames,
      pinnedChannels: state.pinnedChannels,
      lockedGroups: state.lockedGroups,
      lockedChannels: state.lockedChannels,
      parentalPinHash: state.parentalPinHash,
      parentalPinSalt: state.parentalPinSalt,
      reminders: state.reminders,
      keywordAlerts: state.keywordAlerts,
      profiles: state.profiles,
      activeProfileId: state.activeProfileId,
      profileData,
      countryFilter: state.countryFilter,
      qualityFilter: state.qualityFilter,
    };
  }

  function exportFavoritesM3u() {
    const result = window.FavoritesExportPolicy.buildFavoritesM3u(state.favorites);
    if (!result.count) {
      showToast(t('favoritesM3uExportEmpty'), 'warn');
      return;
    }
    const date = new Date().toISOString().slice(0, 10);
    downloadBlob(result.text, `4kings-favorites-${date}.m3u`, 'audio/x-mpegurl');
    showToast(`${t('favoritesM3uExportDone')} (${result.count})`, 'good');
  }

  function exportFavoritesShared() {
    if (!window.FavoritesTransferPolicy) return;
    const result = window.FavoritesTransferPolicy.buildTransferJson(state.favorites);
    if (!result.count) {
      showToast(t('favoritesSharedExportEmpty'), 'warn');
      return;
    }
    const date = new Date().toISOString().slice(0, 10);
    downloadBlob(result.text, `4kings-favorites-shared-${date}.json`, 'application/json');
    showToast(t('favoritesSharedExportDone'), 'good');
  }

  function exportData() {
    const oversizedLocal = (state.customSources || []).some(source => source && source._local && typeof source.content === 'string' && source.content.length > 4 * 1024 * 1024);
    if (oversizedLocal) { showToast(state.lang==='fa' ? 'یکی از فایل‌های محلی بزرگ‌تر از ۴ مگابایت است و در پشتیبان قرار نمی‌گیرد' : 'A local playlist exceeds 4 MB and cannot be backed up', 'error'); return; }
    const includeHistory = window.confirm(state.lang === 'fa'
      ? 'آیا می‌خواهید تاریخچهٔ کانال‌های اخیر و عادت‌های تماشا را هم در این فایل خروجی قرار دهید؟ پیش‌فرض خیر است.'
      : 'Include recent-channel history and viewing habits in this export? Default is no.');
    const payload = buildBackupPayload(includeHistory);
    let content;
    try { content = JSON.stringify(payload, null, 2); }
    catch (_) { showToast(state.lang==='fa' ? 'ساخت پشتیبان ناموفق بود' : 'Could not create backup', 'error'); return; }
    if (content.length > 10 * 1024 * 1024) { showToast(state.lang==='fa' ? 'حجم پشتیبان از ۱۰ مگابایت بیشتر است' : 'Backup exceeds 10 MB', 'error'); return; }
    if (window.desktopAPI && window.desktopAPI.saveTextFile) {
      window.desktopAPI.saveTextFile({ defaultName: '4kings-tv-desktop-backup.json', content, filters: [{ name: 'JSON', extensions: ['json'] }] })
        .then((res) => { if (res && !res.canceled) showToast(t('exported'), 'good'); })
        .catch(() => downloadBlob(content, '4kings-tv-desktop-backup.json'));
    } else {
      downloadBlob(content, '4kings-tv-desktop-backup.json');
      showToast(t('exported'), 'good');
    }
  }

  let encryptedBackupResolver = null;
  function requestEncryptedBackupPassphrase(confirmPassphrase = false) {
    return new Promise(resolve => {
      const modal = document.getElementById('encryptedBackupModal');
      const input = document.getElementById('encryptedBackupPassword');
      const confirm = document.getElementById('encryptedBackupConfirm');
      const confirmRow = document.getElementById('encryptedConfirmRow');
      if (!modal || !input || !confirm) { resolve(null); return; }
      encryptedBackupResolver = resolve;
      input.value = ''; confirm.value = '';
      input.autocomplete = confirmPassphrase ? 'new-password' : 'current-password';
      if (confirmRow) confirmRow.style.display = confirmPassphrase ? '' : 'none';
      const fa = state.lang === 'fa';
      document.getElementById('encryptedBackupTitle').textContent = confirmPassphrase ? (fa ? 'رمزگذاری پشتیبان' : 'Encrypt backup') : (fa ? 'بازکردن پشتیبان رمزگذاری‌شده' : 'Unlock encrypted backup');
      document.getElementById('encryptedBackupSub').textContent = confirmPassphrase
        ? (fa ? 'گذرواژه‌ای قوی با دست‌کم ۱۲ نویسه انتخاب و جداگانه منتقل کنید.' : 'Choose a strong passphrase of at least 12 characters and transfer it separately.')
        : (fa ? 'گذرواژهٔ هنگام خروجی‌گرفتن را وارد کنید؛ در برنامه ذخیره نمی‌شود.' : 'Enter the export passphrase. It is never stored by the app.');
      document.getElementById('encryptedPasswordLabel').textContent = fa ? 'گذرواژه' : 'Passphrase';
      document.getElementById('encryptedConfirmLabel').textContent = fa ? 'تکرار گذرواژه' : 'Confirm passphrase';
      modal.classList.add('show'); modal.setAttribute('aria-hidden','false');
      setTimeout(() => input.focus(), 20);
    });
  }

  function resolveEncryptedBackupPrompt(value) {
    const modal = document.getElementById('encryptedBackupModal');
    if (modal) { modal.classList.remove('show'); modal.setAttribute('aria-hidden','true'); }
    const input = document.getElementById('encryptedBackupPassword');
    const confirm = document.getElementById('encryptedBackupConfirm');
    if (input) input.value = '';
    if (confirm) confirm.value = '';
    const resolver = encryptedBackupResolver; encryptedBackupResolver = null;
    if (resolver) resolver(value);
  }

  function confirmEncryptedBackupPrompt() {
    const pass = String(document.getElementById('encryptedBackupPassword')?.value || '');
    const confirmRow = document.getElementById('encryptedConfirmRow');
    const confirm = String(document.getElementById('encryptedBackupConfirm')?.value || '');
    const creating = !!(confirmRow && confirmRow.style.display !== 'none');
    if (creating && pass.length < 12) { showToast(state.lang==='fa' ? 'گذرواژه باید دست‌کم ۱۲ نویسه باشد.' : 'Use a passphrase with at least 12 characters.', 'error'); return; }
    if (creating && pass !== confirm) { showToast(state.lang==='fa' ? 'گذرواژه‌ها یکسان نیستند.' : 'Passphrases do not match.', 'error'); return; }
    if (!pass) { showToast(state.lang==='fa' ? 'گذرواژه را وارد کنید.' : 'Enter a passphrase.', 'error'); return; }
    resolveEncryptedBackupPrompt(pass);
  }

  function bytesToBase64(bytes) {
    let binary = '';
    for (let i = 0; i < bytes.length; i += 0x8000) binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
    return btoa(binary);
  }

  function base64ToBytes(value, maxLength = 16 * 1024 * 1024) {
    if (typeof value !== 'string' || value.length > maxLength || !/^[A-Za-z0-9+/]*={0,2}$/.test(value)) throw new Error('Invalid encrypted backup encoding');
    const binary = atob(value);
    return Uint8Array.from(binary, ch => ch.charCodeAt(0));
  }

  async function deriveBackupKey(passphrase, salt, iterations) {
    if (!window.crypto || !window.crypto.subtle) throw new Error('Secure encryption is unavailable in this runtime');
    const material = await window.crypto.subtle.importKey('raw', new TextEncoder().encode(passphrase), 'PBKDF2', false, ['deriveKey']);
    return window.crypto.subtle.deriveKey({ name: 'PBKDF2', salt, iterations, hash: 'SHA-256' }, material,
      { name: 'AES-GCM', length: 256 }, false, ['encrypt','decrypt']);
  }

  async function encryptBackupPayload(payload, passphrase) {
    const raw = JSON.stringify(payload);
    if (raw.length > 10 * 1024 * 1024) throw new Error('Backup exceeds 10 MB');
    const salt = window.crypto.getRandomValues(new Uint8Array(16));
    const iv = window.crypto.getRandomValues(new Uint8Array(12));
    const iterations = 310000;
    const key = await deriveBackupKey(passphrase, salt, iterations);
    const aad = new TextEncoder().encode('4KingsTV encrypted backup v1');
    const ciphertext = await window.crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: aad }, key, new TextEncoder().encode(raw));
    return JSON.stringify({ format: '4kings-tv-encrypted-backup', version: 1, cipher: 'AES-256-GCM', kdf: 'PBKDF2-SHA-256',
      iterations, salt: bytesToBase64(salt), iv: bytesToBase64(iv), ciphertext: bytesToBase64(new Uint8Array(ciphertext)) }, null, 2);
  }

  async function decryptBackupEnvelope(envelope, passphrase) {
    if (!isPlainRecord(envelope) || envelope.format !== '4kings-tv-encrypted-backup' || envelope.version !== 1 ||
        envelope.cipher !== 'AES-256-GCM' || envelope.kdf !== 'PBKDF2-SHA-256') throw new Error('Unsupported encrypted backup format');
    const iterations = Number(envelope.iterations);
    if (!Number.isInteger(iterations) || iterations < 200000 || iterations > 1000000) throw new Error('Invalid encrypted backup work factor');
    const salt = base64ToBytes(envelope.salt, 128); const iv = base64ToBytes(envelope.iv, 128);
    const ciphertext = base64ToBytes(envelope.ciphertext, 14 * 1024 * 1024);
    if (salt.length !== 16 || iv.length !== 12 || ciphertext.length < 16) throw new Error('Invalid encrypted backup parameters');
    const key = await deriveBackupKey(passphrase, salt, iterations);
    const aad = new TextEncoder().encode('4KingsTV encrypted backup v1');
    let plaintext;
    try { plaintext = await window.crypto.subtle.decrypt({ name: 'AES-GCM', iv, additionalData: aad }, key, ciphertext); }
    catch (_) { throw new Error('Wrong passphrase or damaged encrypted backup'); }
    const decoded = new TextDecoder().decode(plaintext);
    if (decoded.length > 10 * 1024 * 1024) throw new Error('Backup exceeds 10 MB');
    try { return JSON.parse(decoded); } catch (_) { throw new Error('Decrypted backup payload is invalid'); }
  }

  async function exportEncryptedData() {
    const oversizedLocal = (state.customSources || []).some(source => source && source._local && typeof source.content === 'string' && source.content.length > 4 * 1024 * 1024);
    if (oversizedLocal) { showToast(state.lang==='fa' ? 'یکی از فایل‌های محلی بزرگ‌تر از ۴ مگابایت است و در پشتیبان قرار نمی‌گیرد' : 'A local playlist exceeds 4 MB and cannot be backed up', 'error'); return; }
    const passphrase = await requestEncryptedBackupPassphrase(true);
    if (!passphrase) return;
    try {
      const includeHistory = window.confirm(state.lang === 'fa'
        ? 'آیا می‌خواهید تاریخچهٔ کانال‌های اخیر و عادت‌های تماشا را هم در این پشتیبان رمزگذاری‌شده قرار دهید؟ پیش‌فرض خیر است.'
        : 'Include recent-channel history and viewing habits in this encrypted backup? Default is no.');
      const content = await encryptBackupPayload(buildBackupPayload(includeHistory), passphrase);
      if (window.desktopAPI && window.desktopAPI.saveTextFile) {
        const result = await window.desktopAPI.saveTextFile({ defaultName: '4kings-tv-portable-backup.4kenc', content, filters: [{ name: 'Encrypted backup', extensions: ['4kenc'] }] });
        if (result && !result.canceled) showToast(state.lang === 'fa' ? 'پشتیبان رمزگذاری‌شده ذخیره شد.' : 'Encrypted backup saved.', 'good');
      } else { downloadBlob(content, '4kings-tv-portable-backup.4kenc'); showToast(state.lang === 'fa' ? 'پشتیبان رمزگذاری‌شده دانلود شد.' : 'Encrypted backup downloaded.', 'good'); }
    } catch (error) { showToast((state.lang === 'fa' ? 'رمزگذاری ناموفق بود: ' : 'Encryption failed: ') + String(error && error.message || error), 'error'); }
  }

  function isPlainRecord(value) {
    if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
    const proto = Object.getPrototypeOf(value);
    return proto === Object.prototype || proto === null;
  }

  function cleanBackupText(value, max = 300) {
    return typeof value === 'string' ? value.trim().slice(0, max) : '';
  }

  function sanitizeWatchHabits(value) {
    const out = Object.create(null);
    if (!isPlainRecord(value) || Object.keys(value).length > 200) return out;
    for (const [key, hours] of Object.entries(value).slice(0,80)) {
      if (!key || key.length > 240 || !isPlainRecord(hours)) continue;
      const cleanHours = Object.create(null);
      for (const [hour, count] of Object.entries(hours)) {
        if (/^(?:[0-9]|1[0-9]|2[0-3])$/.test(hour) && Number.isFinite(Number(count))) cleanHours[hour] = Math.max(0, Math.min(20, Number(count)));
      }
      out[key] = cleanHours;
    }
    return out;
  }

  function cleanBackupSources(value) {
    if (!Array.isArray(value)) return [];
    return value.slice(0, 8).filter(source => isPlainRecord(source) && isAllowedStreamUrl(source.url)).map(source => ({
      url: cleanBackupText(source.url, 4096),
      label: cleanBackupText(source.label, 120),
      quality: cleanBackupText(source.quality, 30),
      userAgent: cleanBackupText(source.userAgent, 512),
      referer: cleanBackupText(source.referer, 1024),
      origin: cleanBackupText(source.origin, 1024),
    }));
  }

  function cleanBackupChannelMap(value, kind) {
    if (!isPlainRecord(value) || Object.keys(value).length > 20000) throw new Error('Invalid channel map');
    const out = Object.create(null);
    for (const [key, entry] of Object.entries(value)) {
      const safeKey = cleanBackupText(key, 240);
      if (!safeKey || ['__proto__','prototype','constructor'].includes(safeKey)) continue;
      if (kind === 'flags') {
        if (entry === true) out[safeKey] = true;
        continue;
      }
      if (kind === 'names') {
        const name = cleanBackupText(entry, 160);
        if (name) out[safeKey] = name;
        continue;
      }
      if (!isPlainRecord(entry)) continue;
      const sources = cleanBackupSources(entry.sources);
      if (!sources.length) continue;
      out[safeKey] = {
        key: safeKey,
        name: cleanBackupText(entry.name, 200) || 'Channel',
        tvgId: cleanBackupText(entry.tvgId, 240),
        tvgName: cleanBackupText(entry.tvgName, 200),
        originalTvgId: cleanBackupText(entry.originalTvgId, 240),
        country: cleanBackupText(entry.country, 40),
        language: cleanBackupText(entry.language, 40),
        number: Number.isFinite(Number(entry.number)) && entry.number !== null ? Number(entry.number) : null,
        logoUrl: /^https?:\/\//i.test(entry.logoUrl || '') ? cleanBackupText(entry.logoUrl, 2048) : '',
        group: cleanBackupText(entry.group, 160),
        quality: cleanBackupText(entry.quality, 30),
        packId: cleanBackupText(entry.packId, 100),
        sources,
        ...xtreamMetadataForSavedChannel(entry),
        ...(Number.isFinite(Number(entry.savedAt)) ? { savedAt: Number(entry.savedAt) } : {}),
        ...(Number.isFinite(Number(entry.watchedAt)) ? { watchedAt: Number(entry.watchedAt) } : {}),
      };
    }
    return out;
  }

  function validateBackupPayload(payload) {
    if (!isPlainRecord(payload)) throw new Error('Backup must be a JSON object');
    if (payload.app !== '4KingsTV-Desktop') throw new Error('This file is not a 4Kings TV Desktop backup');
    const schema = payload.schema === undefined ? 1 : Number(payload.schema);
    if (![1,2].includes(schema)) throw new Error('Unsupported backup version');
    const clean = { schema };
    if (payload.lang !== undefined) {
      if (!['fa','en'].includes(payload.lang)) throw new Error('Invalid language setting');
      clean.lang = payload.lang;
    }
    if (payload.activePackId !== undefined) clean.activePackId = cleanBackupText(payload.activePackId, 100) || 'full';
    if (payload.sortBy !== undefined) {
      if (!['default','name','group','quality'].includes(payload.sortBy)) throw new Error('Invalid sort setting');
      clean.sortBy = payload.sortBy;
    }
    if (payload.favoritesOnly !== undefined) {
      if (typeof payload.favoritesOnly !== 'boolean') throw new Error('Invalid favorite filter');
      clean.favoritesOnly = payload.favoritesOnly;
    }
    if (payload.volume !== undefined) {
      const volume = Number(payload.volume);
      if (!Number.isFinite(volume)) throw new Error('Invalid volume');
      clean.volume = Math.max(0, Math.min(100, volume));
    }
    if (payload.settings !== undefined) {
      if (!isPlainRecord(payload.settings)) throw new Error('Invalid settings');
      const settings = {};
      for (const [key, value] of Object.entries(payload.settings)) {
        if (!Object.prototype.hasOwnProperty.call(state.settings, key)) continue;
        if (key === 'importAdapterManifests') {
          if (!window.ImportAdapterAPI) continue;
          settings[key] = window.ImportAdapterAPI.normalizeManifests(value);
          continue;
        }
        if (key === 'keyboardShortcuts') {
          settings[key] = window.KeyboardShortcutPolicy.normalizeBindings(value);
          continue;
        }
        if (key === 'buffer') {
          settings[key] = window.BufferProfilePolicy.normalizeBufferProfile(value);
          continue;
        }
        if (key === 'audioLanguagesByChannel' || key === 'subtitleLanguagesByChannel') {
          settings[key] = window.SubtitleTrackPolicy.normalizeSubtitleLanguagePreferences(value);
          continue;
        }
        if (key === 'subtitleDelayByChannel') {
          settings[key] = window.SubtitleTrackPolicy.normalizeSubtitleDelayPreferences(value);
          continue;
        }
        if (key === 'subtitleSizesByChannel') {
          settings[key] = window.SubtitleTrackPolicy.normalizeSubtitleSizePreferences(value);
          continue;
        }
        if (key === 'videoFitMode') {
          settings[key] = window.VideoFitPolicy.normalizeVideoFitMode(value);
          continue;
        }
        if (key === 'videoFitByChannel') {
          settings[key] = window.VideoFitPolicy.normalizeVideoFitPreferences(value);
          continue;
        }
        if (key === 'volumeByChannel') {
          settings[key] = window.ChannelVolumePolicy.normalizeVolumePreferences(value);
          continue;
        }
        if (key === 'playbackEnginesByChannel') {
          settings[key] = window.ChannelPlaybackEnginePolicy.normalizePreferences(value);
          continue;
        }
        if (key === 'defaultVolume') {
          settings[key] = window.ChannelVolumePolicy.normalizeVolume(value);
          continue;
        }
        const expected = state.settings[key];
        if (typeof value !== typeof expected) continue;
        if (typeof value === 'string') settings[key] = value.slice(0, 100);
        else if (typeof value === 'boolean' || (typeof value === 'number' && Number.isFinite(value))) settings[key] = value;
      }
      clean.settings = settings;
    }
    if (payload.favorites !== undefined) clean.favorites = cleanBackupChannelMap(payload.favorites, 'channels');
    if (payload.recent !== undefined) {
      if (!Array.isArray(payload.recent) || payload.recent.length > 1000) throw new Error('Invalid recent channels');
      const recentMap = Object.create(null);
      for (const item of payload.recent.slice(0,80)) {
        if (!isPlainRecord(item)) continue;
        const key = cleanBackupText(item.key, 240);
        const sources = cleanBackupSources(item.sources);
        if (!key || !sources.length) continue;
        recentMap[key] = { key, name: cleanBackupText(item.name,200) || 'Channel', tvgId: cleanBackupText(item.tvgId,240), tvgName: cleanBackupText(item.tvgName,200), originalTvgId: cleanBackupText(item.originalTvgId,240), country: cleanBackupText(item.country,40), language: cleanBackupText(item.language,40), number: Number.isFinite(Number(item.number)) && item.number !== null ? Number(item.number) : null, group: cleanBackupText(item.group,160), logoUrl: /^https?:\/\//i.test(item.logoUrl||'') ? cleanBackupText(item.logoUrl,2048) : '', quality: cleanBackupText(item.quality,30), packId: cleanBackupText(item.packId,100), sources, ...xtreamMetadataForSavedChannel(item), watchedAt: Number.isFinite(Number(item.watchedAt)) ? Number(item.watchedAt) : 0 };
      }
      clean.recent = Object.values(recentMap).slice(0,80);
    }
    if (payload.watchHabits !== undefined) clean.watchHabits = sanitizeWatchHabits(payload.watchHabits);
    if (payload.customSources !== undefined) {
      if (!Array.isArray(payload.customSources) || payload.customSources.length > 50 || payload.customSources.some(source => !isPlainRecord(source))) throw new Error('Invalid custom playlists');
      const sourceIds = new Set();
      clean.customSources = payload.customSources.map((source, index) => {
        const url = cleanBackupText(source.url, 4096);
        const content = typeof source.content === 'string' ? source.content : '';
        if (url && !/^https?:\/\//i.test(url)) throw new Error(`Invalid playlist URL at item ${index+1}`);
        if (!url && (!content.trim() || content.length > 4 * 1024 * 1024)) throw new Error(`Invalid local playlist at item ${index+1}`);
        let id = cleanBackupText(source.id,100);
        if (!/^[a-zA-Z0-9_-]{1,100}$/.test(id) || sourceIds.has(id)) id = `imported_${index}`;
        while (sourceIds.has(id)) id += `_${index}`;
        sourceIds.add(id);
        return { id, name: cleanBackupText(source.name,120) || 'Imported playlist', ...(url ? {url, _local:false} : {url:'', content, _local:true}) };
      });
    }
    for (const [field, kind] of [['hiddenChannels','flags'],['pinnedChannels','flags'],['lockedGroups','flags'],['lockedChannels','flags'],['channelRenames','names']]) {
      if (payload[field] !== undefined) clean[field] = cleanBackupChannelMap(payload[field], kind);
    }
    if (payload.epgMappings !== undefined) clean.epgMappings = cleanBackupChannelMap(payload.epgMappings, 'names');
    if (payload.lastPlayed !== undefined) {
      if (payload.lastPlayed === null) clean.lastPlayed = null;
      else if (isPlainRecord(payload.lastPlayed)) clean.lastPlayed = {
        channelKey: cleanBackupText(payload.lastPlayed.channelKey,240),
        packId: cleanBackupText(payload.lastPlayed.packId,100),
        name: cleanBackupText(payload.lastPlayed.name,200),
      };
      else throw new Error('Invalid last-played entry');
    }
    if (payload.audioOnly !== undefined) {
      if (typeof payload.audioOnly !== 'boolean') throw new Error('Invalid player setting');
      clean.audioOnly = payload.audioOnly;
    }
    if (payload.parentalPinHash !== undefined || payload.parentalPinSalt !== undefined) {
      const hash = cleanBackupText(payload.parentalPinHash,64);
      const salt = cleanBackupText(payload.parentalPinSalt,100);
      if ((hash && !/^[a-f0-9]{64}$/i.test(hash)) || (!!hash !== !!salt)) throw new Error('Invalid parental PIN backup');
      clean.parentalPinHash = hash; clean.parentalPinSalt = salt;
    }
    if (payload.reminders !== undefined) {
      if (!Array.isArray(payload.reminders) || payload.reminders.length > 1000) throw new Error('Invalid reminders');
      clean.reminders = payload.reminders.slice(0,200).filter(isPlainRecord).map(r => ({
        id: cleanBackupText(r.id,300), channelKey: cleanBackupText(r.channelKey,240),
        channelName: cleanBackupText(r.channelName,200), title: cleanBackupText(r.title,300),
        startMs: Number(r.startMs), stopMs: Number(r.stopMs), packId: cleanBackupText(r.packId,100),
        ...(typeof r.record === 'boolean' ? {record:r.record} : {}),
        ...(r._fired === true ? {_fired:true} : {}),
        ...(Number.isFinite(Number(r.snoozedUntilMs)) && Number(r.snoozedUntilMs) > Date.now() && Number(r.snoozedUntilMs) <= Date.now() + 16 * 60000
          ? {snoozedUntilMs:Number(r.snoozedUntilMs), _fired:false} : {}),
      })).filter(r => r.id && r.channelKey && Number.isFinite(r.startMs) && Number.isFinite(r.stopMs));
    }
    if (payload.keywordAlerts !== undefined) {
      if (!Array.isArray(payload.keywordAlerts) || payload.keywordAlerts.length > 200) throw new Error('Invalid keyword alerts');
      clean.keywordAlerts = payload.keywordAlerts.slice(0,50).filter(x => typeof x === 'string').map(x => x.trim().slice(0,100)).filter(Boolean);
    }
    if (payload.profiles !== undefined) {
      if (!Array.isArray(payload.profiles) || payload.profiles.length > 50) throw new Error('Invalid profiles');
      clean.profiles = payload.profiles.slice(0,10).filter(isPlainRecord).map((x,i) => ({id:cleanBackupText(x.id,100)||`profile_${i}`,name:cleanBackupText(x.name,100)||'Profile'}));
      if (!clean.profiles.length) clean.profiles = [{id:'default',name:'Default'}];
    }
    if (payload.activeProfileId !== undefined) clean.activeProfileId = cleanBackupText(payload.activeProfileId,100) || 'default';
    if (payload.profileData !== undefined) {
      if (!isPlainRecord(payload.profileData) || Object.keys(payload.profileData).length > 10) throw new Error('Invalid profile data');
      const allowedIds = new Set((clean.profiles || state.profiles).map(profile => profile.id));
      clean.profileData = Object.create(null);
      for (const [id, snapshot] of Object.entries(payload.profileData)) {
        if (!allowedIds.has(id) || !isPlainRecord(snapshot)) continue;
        const validated = validateBackupPayload({ ...snapshot, app: '4KingsTV-Desktop', schema: 2 });
        delete validated.schema;
        clean.profileData[id] = validated;
      }
    }
    for (const field of ['countryFilter','qualityFilter']) {
      if (payload[field] !== undefined) clean[field] = cleanBackupText(payload[field],40) || '__all__';
    }
    return clean;
  }

  function mergePortableBackup(incoming) {
    const mergeByKey = (local, remote, keyField, max) => {
      const map = new Map();
      for (const item of [...(Array.isArray(local) ? local : []), ...(Array.isArray(remote) ? remote : [])]) {
        const key = item && item[keyField]; if (key) map.set(key, { ...(map.get(key) || {}), ...item });
      }
      return [...map.values()].slice(-max);
    };
    const mergeMap = (local, remote) => ({ ...(local && typeof local === 'object' ? local : {}), ...(remote && typeof remote === 'object' ? remote : {}) });
    const mergeHabits = (local, remote) => {
      const out = Object.create(null);
      for (const key of new Set([...Object.keys(local || {}), ...Object.keys(remote || {})])) {
        out[key] = Object.create(null);
        for (const hour of new Set([...Object.keys((local||{})[key] || {}), ...Object.keys((remote||{})[key] || {})]))
          out[key][hour] = Math.max(Number((local||{})[key]?.[hour]) || 0, Number((remote||{})[key]?.[hour]) || 0);
      }
      return out;
    };
    const mergeAlerts = (local, remote) => [...new Map([...(local||[]), ...(remote||[])].map(value => [normalizeText(value), value])).values()].slice(0,50);
    const result = { ...incoming };
    result.favorites = mergeMap(state.favorites, incoming.favorites);
    result.hiddenChannels = mergeMap(state.hiddenChannels, incoming.hiddenChannels);
    result.channelRenames = mergeMap(state.channelRenames, incoming.channelRenames);
    result.pinnedChannels = mergeMap(state.pinnedChannels, incoming.pinnedChannels);
    result.lockedGroups = mergeMap(state.lockedGroups, incoming.lockedGroups);
    result.lockedChannels = mergeMap(state.lockedChannels, incoming.lockedChannels);
    result.epgMappings = mergeMap(state.epgMappings, incoming.epgMappings);
    result.watchHabits = mergeHabits(state.watchHabits, incoming.watchHabits);
    result.recent = mergeByKey(state.recent, incoming.recent, 'key', 80).sort((a,b)=>(Number(b.watchedAt)||0)-(Number(a.watchedAt)||0)).slice(0,80);
    result.reminders = mergeByKey(state.reminders, incoming.reminders, 'id', 200);
    result.customSources = mergeByKey(state.customSources, incoming.customSources, 'id', 50);
    result.keywordAlerts = mergeAlerts(state.keywordAlerts, incoming.keywordAlerts);
    result.profiles = mergeByKey(state.profiles, incoming.profiles, 'id', 10);
    const mergedSnapshots = { ...(state.profileData || {}) };
    for (const [id, snapshot] of Object.entries(incoming.profileData || {})) {
      const old = mergedSnapshots[id] || {};
      mergedSnapshots[id] = { ...old, ...snapshot,
        favorites: mergeMap(old.favorites, snapshot.favorites),
        hiddenChannels: mergeMap(old.hiddenChannels, snapshot.hiddenChannels),
        channelRenames: mergeMap(old.channelRenames, snapshot.channelRenames),
        pinnedChannels: mergeMap(old.pinnedChannels, snapshot.pinnedChannels),
        lockedGroups: mergeMap(old.lockedGroups, snapshot.lockedGroups),
        lockedChannels: mergeMap(old.lockedChannels, snapshot.lockedChannels),
        watchHabits: mergeHabits(old.watchHabits, snapshot.watchHabits),
        recent: mergeByKey(old.recent, snapshot.recent, 'key', 80).sort((a,b)=>(Number(b.watchedAt)||0)-(Number(a.watchedAt)||0)).slice(0,80),
        reminders: mergeByKey(old.reminders, snapshot.reminders, 'id', 200),
        customSources: mergeByKey(old.customSources, snapshot.customSources, 'id', 50),
        keywordAlerts: mergeAlerts(old.keywordAlerts, snapshot.keywordAlerts),
      };
    }
    result.profileData = mergedSnapshots;
    return result;
  }

  function backupPreviewText(data, encryptedPortable = false) {
    const count = value => Array.isArray(value) ? value.length : (value && typeof value === 'object' ? Object.keys(value).length : 0);
    if (encryptedPortable) return state.lang === 'fa'
      ? `این پشتیبان رمزگذاری‌شده با علاقه‌مندی‌ها، تاریخچه، یادآورها، عادت‌های تماشا و پروفایل‌های این دستگاه ادغام می‌شود؛ تنظیمات هم‌نام از فایل واردشده اولویت می‌گیرند. URL پلی‌لیست‌ها داخل فایل رمزگذاری شده‌اند. ادامه می‌دهید؟`
      : `This encrypted portable backup will merge favorites, history, reminders, watch habits, and profiles; imported matching settings take precedence. Playlist URLs are encrypted in the file. Continue?`;
    const importedManifests = count(data.settings && data.settings.importAdapterManifests);
    return state.lang === 'fa'
      ? `این فایل جایگزین داده‌های متناظر فعلی می‌شود. علاقه‌مندی: ${count(data.favorites)}، تاریخچهٔ اخیر: ${count(data.recent)}، عادت تماشا: ${count(data.watchHabits)}؛ منابع سفارشی: ${count(data.customSources)}، یادآورها: ${count(data.reminders)}، manifestهای واردسازی: ${importedManifests}. با ادامه، تاریخچه و عادت‌های موجود در فایل هم وارد می‌شوند. فایل ممکن است URL پلی‌لیست داشته باشد. ادامه می‌دهید؟`
      : `This backup replaces matching local data. Favorites: ${count(data.favorites)}, recent history: ${count(data.recent)}, viewing-habit records: ${count(data.watchHabits)}; custom playlists: ${count(data.customSources)}, reminders: ${count(data.reminders)}, import manifests: ${importedManifests}. Continuing also imports any included viewing history and habits. Playlist URLs may be present. Continue?`;
  }

  function backupImportErrorText(error) {
    const message = String(error && error.message ? error.message : 'Invalid backup');
    if (state.lang !== 'fa') return message;
    if (/Wrong passphrase|damaged encrypted/i.test(message)) return 'گذرواژه اشتباه است یا فایل رمزگذاری‌شده آسیب دیده است.';
    if (/Unsupported encrypted backup/i.test(message)) return 'قالب پشتیبان رمزگذاری‌شده پشتیبانی نمی‌شود.';
    if (/not a 4Kings TV Desktop backup/i.test(message)) return 'این فایل پشتیبان 4Kings TV Desktop نیست.';
    if (/Unsupported backup version/i.test(message)) return 'نسخهٔ فایل پشتیبان پشتیبانی نمی‌شود.';
    if (/larger than the supported limit/i.test(message)) return 'حجم فایل پشتیبان بیشتر از حد مجاز است.';
    if (/larger than 10 MB/i.test(message)) return 'حجم فایل پشتیبان بیشتر از ۱۰ مگابایت است.';
    if (/Choose a JSON/i.test(message)) return 'یک فایل JSON انتخاب کنید.';
    if (/Invalid local playlist/i.test(message)) return 'یکی از پلی‌لیست‌های محلی در فایل پشتیبان نامعتبر یا بیش از حد بزرگ است.';
    if (/Invalid playlist URL/i.test(message)) return 'آدرس یکی از پلی‌لیست‌ها نامعتبر است.';
    if (/Invalid parental PIN/i.test(message)) return 'بخش PIN والدین در پشتیبان نامعتبر است.';
    if (/Invalid|Missing|must be|larger than|Unsupported/i.test(message)) return 'ساختار فایل پشتیبان معتبر نیست؛ فایل اصلی تغییری نکرد.';
    return 'خواندن فایل پشتیبان ناموفق بود؛ فایل اصلی تغییری نکرد.';
  }

  async function importSharedFavoritesPayload(fileText) {
    // Small cross-platform favorites file (Android <-> Windows): merge, never replace.
    const policy = window.FavoritesTransferPolicy;
    if (!policy) throw new Error('Shared favorites support is unavailable');
    const parsed = policy.parseTransferJson(fileText);
    if (!parsed.count) {
      showToast(t('favoritesSharedImportNone'), 'warn');
      return;
    }
    const known = parsed.keys.filter(key => !!getChannelByKey(key)).length;
    const question = t('favoritesSharedImportConfirm').replace('{count}', String(parsed.count));
    if (!window.confirm(question)) return;
    let added = 0;
    for (const key of parsed.keys) {
      if (state.favorites[key]) continue;
      const ch = getChannelByKey(key);
      state.favorites[key] = ch ? {
        key: ch.key,
        name: ch.name,
        tvgId: ch.tvgId || '',
        tvgName: ch.tvgName || '',
        originalTvgId: ch.originalTvgId || '',
        country: ch.country || '',
        language: ch.language || '',
        number: Number.isFinite(ch.number) ? ch.number : null,
        logoUrl: ch.logoUrl || '',
        group: ch.group || '',
        quality: ch.quality || '',
        packId: ch.packId || state.activePackId,
        sources: (ch.sources || []).slice(0, 8),
        ...xtreamMetadataForSavedChannel(ch),
        savedAt: Date.now(),
      } : {
        key,
        name: key,
        tvgId: key.startsWith('id:') ? key.slice(3) : '',
        tvgName: '',
        originalTvgId: '',
        country: '',
        language: '',
        number: null,
        logoUrl: '',
        group: '',
        quality: '',
        packId: state.activePackId,
        sources: [],
        savedAt: Date.now(),
      };
      added += 1;
    }
    persist();
    renderNav();
    if (state.nav === 'favorites') {
      refreshCurrentView();
    } else if (state.favoritesOnly) {
      applyFilter(); renderGroups(); renderChannelList();
    }
    if (!added) {
      showToast(t('favoritesSharedImportNone'), 'warn');
      return;
    }
    showToast(
      t('favoritesSharedImportDone').replace('{added}', String(added)).replace('{known}', String(known)),
      'good'
    );
  }

  async function importDataFile(file) {
    // A backup can carry its own PIN and lock list, so importing one would remove the active lock.
    if (isParentalControlLocked()) { showParentalPinRequired(); return; }
    try {
      if (!file || !/\.(json|4kenc)$/i.test(file.name || '')) throw new Error('Choose a JSON or encrypted backup file');
      if (file.size > 15 * 1024 * 1024) throw new Error('Backup is larger than the supported limit');
      const fileText = await file.text();
      let payload = JSON.parse(fileText);
      if (payload && payload.format === '4kings-tv-favorites') {
        await importSharedFavoritesPayload(fileText);
        return;
      }
      const encryptedPayload = !!(payload && payload.format === '4kings-tv-encrypted-backup');
      if (!encryptedPayload && file.size > 10 * 1024 * 1024) throw new Error('Backup is larger than the supported limit');
      if (encryptedPayload) {
        const passphrase = await requestEncryptedBackupPassphrase(false);
        if (!passphrase) return;
        payload = await decryptBackupEnvelope(payload, passphrase);
      }
      let data = validateBackupPayload(payload);
      if (!window.confirm(backupPreviewText(data, encryptedPayload))) return;
      if (encryptedPayload) data = mergePortableBackup(data);
      if (data.lang) state.lang = data.lang;
      if (data.activePackId) state.activePackId = data.activePackId;
      if (data.settings) state.settings = { ...state.settings, ...data.settings };
      if (data.sortBy) state.sortBy = data.sortBy;
      if (typeof data.favoritesOnly === 'boolean') state.favoritesOnly = data.favoritesOnly;
      if (Number.isFinite(data.volume)) el.volumeRange.value = String(data.volume);
      for (const field of ['epgMappings','favorites','recent','watchHabits','customSources','hiddenChannels','channelRenames','pinnedChannels','lockedGroups','lockedChannels','lastPlayed','audioOnly','parentalPinHash','parentalPinSalt','reminders','keywordAlerts','profiles','activeProfileId','profileData','countryFilter','qualityFilter']) {
        if (Object.prototype.hasOwnProperty.call(data, field)) state[field] = data[field];
      }
      state.parentalUnlocked = false;
      normalizeSettings();
      persist();
      applySettingsToUI();
      applyLanguage();
      renderPacks();
      renderCustomSourcesList();
      renderImportAdapterManifests();
      renderProfilesUi();
      renderKeywordAlertsUi();
      renderParentalStatus();
      renderRemindersList();
      applyFilter(); renderGroups(); renderChannelList();
      showToast(t('imported'), 'good');
    } catch (e) {
      console.error('Backup import rejected:', e && e.message ? e.message : e);
      showToast(backupImportErrorText(e), 'error');
    }
  }

  function syncAudioOnlyOverlay() {
    const tEl = document.getElementById('audioOnlyTitle');
    const sEl = document.getElementById('audioOnlySub');
    const ch = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
    if (tEl) tEl.textContent = state.lang === 'fa' ? 'رادیو / فقط صدا' : 'Radio / Audio only';
    if (sEl) {
      const name = ch ? channelDisplayName(ch) : '';
      sEl.textContent = state.lang === 'fa'
        ? (name ? `تصویر پنهان است — این حالت استریم را به صدای خالص تبدیل نمی‌کند (${name})` : 'تصویر پنهان است؛ برنامه نمی‌تواند استریم ویدیویی را به صدای خالص تبدیل کند.')
        : (name ? `Video is hidden — this does not convert the stream to audio-only (${name})` : 'Video is hidden; the app cannot convert a video stream to a true audio-only stream.');
    }
  }

  function toggleAudioOnly() {
    if (state.playing.activeEngine === 'libvlc') {
      showToast(state.lang === 'fa' ? 'حالت فقط‌صدا با موتور libVLC هنوز پشتیبانی نمی‌شود.' : 'Audio-only mode is not supported with libVLC yet.', 'warn');
      return;
    }
    state.audioOnly = !state.audioOnly;
    document.body.classList.toggle('audio-only', state.audioOnly);
    if (el.btnAudioOnly) el.btnAudioOnly.classList.toggle('active', state.audioOnly);
    syncAudioOnlyOverlay();
    persist();
  }

  async function toggleAlwaysOnTop() {
    if (window.desktopAPI && window.desktopAPI.toggleAlwaysOnTop) {
      const v = await window.desktopAPI.toggleAlwaysOnTop();
      state.alwaysOnTop = !!v;
    } else {
      state.alwaysOnTop = !state.alwaysOnTop;
    }
    if (el.btnAlwaysOnTop) el.btnAlwaysOnTop.classList.toggle('active', state.alwaysOnTop);
  }

  function toggleMiniPlayer() {
    // Resize the native libVLC child window after CSS has resized its container.
    document.body.classList.toggle('mini-player');
    if (el.btnMiniPlayer) el.btnMiniPlayer.classList.toggle('active', document.body.classList.contains('mini-player'));
    if (state.playing.activeEngine === 'libvlc' && window.desktopAPI && window.desktopAPI.notifyLibVlcLayoutChange) {
      const attemptId = activeLibVlcAttemptId;
      requestAnimationFrame(() => requestAnimationFrame(() => {
        if (attemptId !== activeLibVlcAttemptId) return;
        window.desktopAPI.notifyLibVlcLayoutChange(attemptId).catch(() => {});
      }));
    }
  }

  async function openCurrentInVlc() {
    const ch = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
    if (!ch || !ch.sources || !ch.sources.length) { showToast(t('noLink'), 'error'); return; }
    if (refuseIfLocked(ch)) return;
    const src = ch.sources[state.playing.sourceIndex] || ch.sources[0];
    if (window.desktopAPI && window.desktopAPI.openInVlc) {
      const res = await window.desktopAPI.openInVlc(src.url);
      if (!res || !res.ok) showToast(t('error'), 'error');
    } else {
      openExternal(src.url);
    }
  }

  function handleTrayCommand(cmd) {
    if (cmd === 'toggle-play') togglePlayPause();
    else if (cmd === 'next') playRelative(1);
    else if (cmd === 'prev') playRelative(-1);
  }

  // ---------------- EPG (lightweight) ----------------
  state.epg = { loaded:false, loading:false, lastFetch:0, map:{}, playlistUrl: state._pendingEpgUrl || '' }; // map: normalized id/name -> [{s,e,t}]
  const { normalizeKey: epgNorm, simplifyId: epgSimplifyId } = window.EpgParser;
  // Cheap check only: the worker rejects guides that are cut off or unreadable.
  function isValidXmltvText(xml) { return /<tv[\s>]/i.test(String(xml || '').slice(0, 65536)); }

  const EPG_LOCAL_GUIDE_KEY = '4kings_desktop_epg_local';
  // The loaded guide belongs to one playlist address ('' = the built-in guide). Load the right one when that changes.
  function ensureEpgForPlaylist() {
    const wanted = state.epg.playlistUrl || '';
    if (!state.epg.loaded || state.epg.loading || state.epg.guideFor === wanted) return;
    try { if (localStorage.getItem(EPG_LOCAL_GUIDE_KEY)) return; } catch (_) { /* no local guide marker */ }
    state.epg.lastFetch = 0;
    fetchEpg().catch(() => {});
  }

  // ---------------------------------------------------------------------------
  // Per-day guide files (guide-YYYY-MM-DD.xml.gz) published next to the full
  // guide. The publication manifest lists their SHA-256 digests under
  // "artifacts"; when every day in the import window is listed and verified,
  // the small day files replace the full-guide download. Any doubt falls
  // back to the full guide.
  // ---------------------------------------------------------------------------
  function epgDayStamp(date) {
    const pad = value => String(value).padStart(2, '0');
    return `${date.getUTCFullYear()}-${pad(date.getUTCMonth() + 1)}-${pad(date.getUTCDate())}`;
  }

  function epgDayPath(guideRelativePath, date) {
    const rel = String(guideRelativePath || '');
    const slash = rel.lastIndexOf('/');
    const dir = slash >= 0 ? rel.slice(0, slash + 1) : '';
    return `${dir}guide-${epgDayStamp(date)}.xml.gz`;
  }

  async function dailyEpgPlan(manifest, guideRelativePath, nowMs) {
    if (!manifest || typeof manifest !== 'object' || !manifest.artifacts || typeof manifest.artifacts !== 'object') return null;
    const dayStartMs = Math.floor(nowMs / 86400000) * 86400000;
    const files = [];
    for (const offset of [-1, 0, 1, 2]) {
      const path = epgDayPath(guideRelativePath, new Date(dayStartMs + offset * 86400000));
      const record = manifest.artifacts[path];
      if (!record || typeof record.sha256 !== 'string' || !/^[a-f0-9]{64}$/i.test(record.sha256)) return null;
      files.push({
        path,
        sha256: record.sha256.toLowerCase(),
        bytes: Number.isFinite(record.bytes) && record.bytes > 0 ? record.bytes : null,
      });
    }
    return files;
  }

  async function decodeGzipBytes(buffer) {
    if (typeof DecompressionStream === 'undefined') throw new Error('gzip decompression unavailable');
    const stream = new Blob([buffer]).stream().pipeThrough(new DecompressionStream('gzip'));
    return await new Response(stream).text();
  }

  async function sha256BytesHex(buffer) {
    if (!globalThis.crypto || !globalThis.crypto.subtle) throw new Error('SHA-256 unavailable');
    const digest = await globalThis.crypto.subtle.digest('SHA-256', buffer);
    return Array.from(new Uint8Array(digest)).map(b => b.toString(16).padStart(2, '0')).join('');
  }

  function mergeXmltvDayTexts(texts) {
    const channels = new Map();
    const seenProgrammes = new Set();
    const programmes = [];
    const element = /<(channel|programme)\b((?:"[^"]*"|'[^']*'|[^>"])*?)(?:\/>|>([\s\S]*?)<\/\1\s*>)/g;
    for (const text of texts) {
      element.lastIndex = 0;
      let match;
      while ((match = element.exec(text))) {
        const whole = match[0];
        if (match[1] === 'channel') {
          const idMatch = /\bid\s*=\s*(?:"([^"]*)"|'([^']*)')/.exec(match[2] || '');
          const id = idMatch ? (idMatch[1] !== undefined ? idMatch[1] : idMatch[2]) : '';
          if (id && !channels.has(id)) channels.set(id, whole);
        } else if (!seenProgrammes.has(whole)) {
          // Undated programmes are repeated in every day file; keep one copy.
          seenProgrammes.add(whole);
          programmes.push(whole);
        }
      }
    }
    return `<?xml version="1.0" encoding="UTF-8"?><tv>${[...channels.values()].join('')}${programmes.join('')}</tv>`;
  }

  async function tryDailyEpgFetch() {
    const playlistUrl = ((state.epg && state.epg.playlistUrl) ? String(state.epg.playlistUrl) : '').split(/[?#]/)[0];
    let guideRelativePath = '';
    for (const base of [PAGES_BASE, RAW_BASE]) {
      if (playlistUrl.startsWith(base)) { guideRelativePath = playlistUrl.slice(base.length); break; }
    }
    // Daily files only exist next to this repository's own guides.
    if (!guideRelativePath || !/^guide\.xml(\.gz)?$/i.test(guideRelativePath.split('/').pop() || '')) return null;
    const manifest = await fetchPublicationManifest(false);
    const plan = await dailyEpgPlan(manifest, guideRelativePath, Date.now());
    if (!plan) return null;
    // Raw bytes are fetched here (the main-process fetcher returns only
    // decompressed text) so each day file can be verified against the
    // manifest digest before it is decompressed and merged.
    const texts = await Promise.all(plan.map(async file => {
      const url = PAGES_BASE + file.path;
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 45000);
      try {
        const res = await fetch(url, { cache: 'no-store', signal: controller.signal });
        if (!res.ok) throw new Error('guide day HTTP ' + res.status);
        const buffer = await res.arrayBuffer();
        if (file.bytes != null && buffer.byteLength !== file.bytes) throw new Error('guide day size mismatch');
        if ((await sha256BytesHex(buffer)) !== file.sha256) throw new Error('guide day checksum mismatch');
        return await decodeGzipBytes(buffer);
      } finally { clearTimeout(timer); }
    }));
    const merged = mergeXmltvDayTexts(texts);
    if (!isValidXmltvText(merged)) return null;
    return { ok: true, text: merged, source: `daily guide files (${plan.length})` };
  }

  async function fetchEpg(preloadedXml = '', preloadedSource = '', skipCache = false) {
    if (state.epg.loading) return false;
    const hasProvidedXml = typeof preloadedXml === 'string' && preloadedXml.length > 0;
    if (!hasProvidedXml && state.epg.loaded && (Date.now() - state.epg.lastFetch) < 6*60*60*1000) return true;
    state.epg.loading = true;
    const guideFor = state.epg.playlistUrl || '';
    try { const elEpg = document.getElementById('infoEpg'); if (elEpg && !state.epg.loaded) elEpg.textContent = (state.lang==='fa'?'در حال دریافت EPG...':'Loading EPG...'); } catch(_){}
    logEvent('info', 'EPG fetch started');
    let xmlText = hasProvidedXml ? preloadedXml : '';
    let sourceUrl = preloadedSource || '';
    if (!xmlText && !skipCache && !state.epg.loaded && window.desktopAPI && window.desktopAPI.getCachedEpg) {
      try {
        const cachedXml = await window.desktopAPI.getCachedEpg();
        if (typeof cachedXml === 'string' && isValidXmltvText(cachedXml)) {
          xmlText = cachedXml;
          sourceUrl = 'local compressed cache';
        }
      } catch (_) {}
    }
    if (!xmlText && typeof tryDailyEpgFetch === 'function') {
      // Per-day guide files first (small, digest-verified); any failure
      // falls back to the full guide candidates below.
      try {
        const guideResponse = await tryDailyEpgFetch();
        if (guideResponse && guideResponse.ok && isValidXmltvText(guideResponse.text)) {
          xmlText = guideResponse.text;
          sourceUrl = guideResponse.source;
        }
      } catch (_) { /* fall back to the full guide below */ }
    }
    if (!xmlText) {
      const playlistEpg = (state.epg && state.epg.playlistUrl) ? String(state.epg.playlistUrl).trim() : '';
      const urls = [];
      if (playlistEpg) {
        urls.push(playlistEpg);
        if (/\.gz$/i.test(playlistEpg)) urls.push(playlistEpg.replace(/\.gz$/i, ''));
        else if (/\.xml$/i.test(playlistEpg)) urls.push(playlistEpg + '.gz');
      }
      urls.push(
        'https://4kings6114.github.io/IPTV/epg/guide.xml.gz',
        'https://4kings6114.github.io/IPTV/epg/guide.xml',
        'https://raw.githubusercontent.com/4kings6114/IPTV/main/epg/guide.xml.gz'
      );
      const candidates = [...new Set(urls)].slice(0, 5);
      for (const url of candidates) {
        // Panel and custom-guide servers rarely send CORS headers: when the
        // main-process fetcher exists, it goes first and the direct fetch stays as fallback.
        if (window.desktopAPI && typeof window.desktopAPI.fetchRemoteText === 'function') {
          try {
            const viaMain = await window.desktopAPI.fetchRemoteText({
              url,
              timeoutMs: /\.gz(?:[?#]|$)/i.test(url) ? 90000 : 30000,
              maxBytes: 64 * 1024 * 1024,
            });
            if (viaMain && viaMain.ok && typeof viaMain.text === 'string' && isValidXmltvText(viaMain.text)) {
              xmlText = viaMain.text;
              sourceUrl = url;
              break;
            }
          } catch (_) { /* fall through to the renderer fetch below */ }
        }
        const controller = new AbortController();
        let timeout = setTimeout(() => controller.abort(), 12000);
        try {
          const res = await fetch(url, { cache: 'no-store', signal: controller.signal });
          if (!res.ok) continue;
          // The server answered; a large guide on a slow line needs longer than the answer itself.
          clearTimeout(timeout);
          timeout = setTimeout(() => controller.abort(), 90000);
          if (/\.gz(?:[?#]|$)/i.test(url)) {
            if (typeof DecompressionStream === 'undefined' || !res.body) continue;
            const decompressed = res.body.pipeThrough(new DecompressionStream('gzip'));
            xmlText = await new Response(decompressed).text();
          } else xmlText = await res.text();
          if (xmlText && isValidXmltvText(xmlText)) { sourceUrl = url; break; }
          xmlText = '';
        } catch (_) {
          xmlText = '';
        } finally { clearTimeout(timeout); }
      }
    }
    if (!xmlText) {
      state.epg.loading = false;
      state.epg.failedAt = Date.now();
      logEvent('warn', 'EPG not available (no fetch/decompress source)');
      const elEpg = document.getElementById('infoEpg');
      if (elEpg && !state.epg.loaded) elEpg.textContent = state.lang==='fa' ? 'EPG در دسترس نیست' : 'EPG not available';
      return false;
    }
    try {
      if (window.ImportAdapterAPI) window.ImportAdapterAPI.assertTextInput('xmltv', xmlText);
      const adapter = window.ImportAdapterAPI && window.ImportAdapterAPI.getAdapter('xmltv');
      const { map, count: programmeCount } = await window.EpgParser.parseInWorker(xmlText, adapter ? adapter.maxRecords : 500000);
      if (window.ImportAdapterAPI) window.ImportAdapterAPI.assertRecordCount('xmltv', programmeCount);
      state.epg.map = map;
      state.epg.loaded = true;
      state.epg.guideFor = guideFor;
      const fromCache = sourceUrl === 'local compressed cache';
      if (!fromCache) {
        try {
          if (hasProvidedXml) localStorage.setItem(EPG_LOCAL_GUIDE_KEY, '1');
          else localStorage.removeItem(EPG_LOCAL_GUIDE_KEY);
        } catch (_) {}
      }
      // The disk cache has no age, so show it at once but still ask the network for a newer guide.
      // A guide the user imported from a file is kept as is.
      let refreshCachedGuide = fromCache;
      try { if (localStorage.getItem(EPG_LOCAL_GUIDE_KEY)) refreshCachedGuide = false; } catch (_) {}
      state.epg.lastFetch = refreshCachedGuide ? 0 : Date.now();
      if (refreshCachedGuide) setTimeout(() => { fetchEpg().catch(() => {}); }, 4000);
      if (window.desktopAPI && window.desktopAPI.cacheEpg && sourceUrl !== 'local compressed cache') {
        window.desktopAPI.cacheEpg(xmlText).catch(() => {});
      }
      logEvent('good', 'EPG parsed: ' + Object.keys(map).length + ' keys, ' + programmeCount + ' programmes (' + sourceUrl + ')');
      if (sourceUrl !== 'local compressed cache') showToast(state.lang === 'fa'
        ? `راهنمای برنامه‌ها به‌روز شد · ${programmeCount.toLocaleString('fa-IR')} برنامه`
        : `TV guide updated · ${programmeCount.toLocaleString('en-US')} programmes`, 'notice-epg');
      // refresh current channel info
      const cur = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
      if (cur) updateChannelInfoPanel(cur);
      renderSmartHome();
      return true;
    } catch (e) {
      logEvent('error', 'EPG parse failed: ' + (e && e.message ? e.message : e));
      const elEpg = document.getElementById('infoEpg');
      if (elEpg && !state.epg.loaded) elEpg.textContent = state.lang==='fa' ? 'خطا در خواندن EPG' : 'EPG parse error';
      return false;
    } finally {
      state.epg.loading = false;
      if (state.epg.loaded && !hasProvidedXml && (state.epg.playlistUrl || '') !== guideFor) setTimeout(ensureEpgForPlaylist, 0);
      if (el.epgGuidePanel && el.epgGuidePanel.style.display !== 'none' && state.epg.loaded) renderEpgGuide();
    }
  }

  function epgOffsetMs() {
    return ((Number(state.settings && state.settings.epgOffsetMinutes) || 0) * 60000);
  }
  function epgShiftedItem(it) {
    if (!it) return null;
    const sh = epgOffsetMs();
    if (!sh) return it;
    return { ...it, s: it.s + sh, e: it.e + sh, _rawS: it.s, _rawE: it.e };
  }
  function getEpgListForChannel(channel) {
    if (!state.epg.loaded || !channel) return null;
    const mapped = state.epgMappings && state.epgMappings[channel.key];
    if (mapped && state.epg.map[epgNorm(mapped)]) return state.epg.map[epgNorm(mapped)];
    const candidates = [channel.tvgId, channel.originalTvgId, channel.name, channel.tvgName,
      epgSimplifyId(channel.tvgId), epgSimplifyId(channel.originalTvgId)];
    for (const key of candidates) {
      const norm = epgNorm(key);
      if (norm && state.epg.map[norm]) return state.epg.map[norm];
    }
    return null;
  }

  function getNowNextForChannel(channel) {
    const list = getEpgListForChannel(channel);
    if (!list) return null;
    const shift = epgOffsetMs();
    const nowRaw = Date.now() - shift;
    let nowItem = null, nextItem = null;
    for (let i=0;i<list.length;i++) {
      const it = list[i];
      if (it.s <= nowRaw && nowRaw < it.e) { nowItem = it; nextItem = list[i+1] || null; break; }
      if (it.s > nowRaw) { nextItem = it; break; }
    }
    return { now: epgShiftedItem(nowItem), next: epgShiftedItem(nextItem) };
  }

  function renderEpgGuide() {
    const box = el.epgGuideList || document.getElementById('epgGuideList');
    if (!box) return;
    if (!state.epg || !state.epg.loaded) {
      box.innerHTML = `<div class="muted-note">${escapeHtml(state.epg && state.epg.loading ? (state.lang==='fa'?'در حال دریافت EPG...':'Loading EPG...') : (state.lang==='fa'?'EPG بارگذاری نشده؛ در حال دریافت…':'EPG not loaded; fetching…'))}</div>`;
      if (state.epg && !state.epg.loaded && !state.epg.loading) fetchEpg().catch(()=>{});
      return;
    }
    const scope = el.epgGuideScope ? el.epgGuideScope.value : 'filtered';
    const selected = getChannelByKey(state.selectedChannelKey || state.playing.channelKey);
    let channels = scope === 'selected'
      ? (selected ? [selected] : [])
      : (state.filteredChannels || state.channels || []).slice();
    if (!channels.length && scope === 'selected' && selected) channels = [selected];
    const queryText = el.epgGuideSearch ? el.epgGuideSearch.value : '';
    const query = normalizeSearchText(queryText);
    const rawQuery = normalizeText(queryText);
    const nowOnly = !!(el.epgGuideNowOnly && el.epgGuideNowOnly.checked);
    const shift = epgOffsetMs();
    const nowRaw = Date.now() - shift;
    const cutoff = nowRaw - 30 * 60000;
    const results = [];

    for (const channel of channels) {
      const list = getEpgListForChannel(channel);
      if (!list || !list.length) continue;
      let lo = 0, hi = list.length;
      while (lo < hi) {
        const mid = (lo + hi) >> 1;
        if (list[mid].e < cutoff) lo = mid + 1; else hi = mid;
      }
      let added = 0;
      const perChannelLimit = scope === 'selected' ? 30 : 3;
      const scanLimit = scope === 'selected' ? 240 : 60;
      for (let i = lo; i < list.length && i - lo < scanLimit && added < perChannelLimit; i++) {
        const program = list[i];
        const isLive = program.s <= nowRaw && nowRaw < program.e;
        if (program.e < cutoff || (nowOnly && !isLive)) continue;
        const hayText = [channelDisplayName(channel), channel.name, channel.tvgName,
          channel.group, channel.tvgId, program.t, program.d].filter(Boolean).join(' ');
        const hay = normalizeSearchText(hayText);
        if (query && !matchesFuzzySearch(query, hay) && !matchesFuzzySearch(rawQuery, normalizeText(hayText)) && !semanticSearchMatches(query, hay)) continue;
        results.push({ channel, program, isLive });
        added++;
        if (results.length >= 250) break;
      }
      if (results.length >= 250) break;
    }
    results.sort((a,b) => a.program.s - b.program.s || channelDisplayName(a.channel).localeCompare(channelDisplayName(b.channel), state.lang));
    const shown = results.slice(0, 120);
    if (!shown.length) {
      box.innerHTML = `<div class="muted-note">${escapeHtml(t('epgGuideNoResults'))}</div>`;
      return;
    }
    const fmt = ms => new Date(ms).toLocaleTimeString(state.lang==='fa'?'fa-IR':'en-US',{hour:'2-digit',minute:'2-digit'});
    const fmtD = ms => new Date(ms).toLocaleDateString(state.lang==='fa'?'fa-IR':'en-US',{month:'short',day:'numeric'});
    const rows = shown.map(({channel,program,it,isLive}) => {
      const dispS = program.s + shift;
      const dispE = program.e + shift;
      const rid = channel.key + '|' + program.s;
      const hasRem = (state.reminders || []).some(r => r.id === rid);
      return `<div class="epg-guide-item ${isLive?'epg-guide-now':''}">
        <div class="epg-guide-time">${escapeHtml(fmtD(dispS))} ${escapeHtml(fmt(dispS))}-${escapeHtml(fmt(dispE))}</div>
        <div class="epg-guide-copy">
          <div class="epg-guide-channel">${escapeHtml(channelDisplayName(channel))}${isLive ? ` <span class="epg-live-tag">${escapeHtml(state.lang==='fa'?'اکنون':'LIVE')}</span>` : ''}</div>
          <div class="epg-guide-title">${escapeHtml(program.t || '')}</div>
          ${program.d ? `<div class="epg-guide-sub">${escapeHtml(program.d.slice(0,140))}</div>` : ''}
        </div>
        <button class="btn-secondary btn-small" data-epg-rem="${escapeHtml(rid)}" data-rem-ch="${escapeHtml(channel.key)}" data-rem-s="${dispS}" data-rem-e="${dispE}" data-rem-title="${escapeHtml(program.t||'')}" ${hasRem?'disabled':''}>${escapeHtml(hasRem ? '✓' : (state.lang==='fa'?'یادآور':'Remind'))}</button>
      </div>`;
    }).join('');
    const countNote = results.length > shown.length
      ? `<div class="muted-note epg-guide-count">${state.lang==='fa' ? `نمایش ${shown.length} مورد نخست از ${results.length}` : `Showing first ${shown.length} of ${results.length} matches`}</div>` : '';
    box.innerHTML = countNote + rows;
    box.querySelectorAll('[data-epg-rem]').forEach(btn => btn.addEventListener('click', () => {
      const id = btn.getAttribute('data-epg-rem');
      const targetCh = getChannelByKey(btn.getAttribute('data-rem-ch'));
      if (!targetCh || (state.reminders||[]).some(r => r.id === id)) return;
      const reminderStart = Number(btn.getAttribute('data-rem-s')||0);
      const reminderStop = Number(btn.getAttribute('data-rem-e')||0);
      const overlaps = overlappingReminders(reminderStart, reminderStop);
      state.reminders.push({ id, channelKey: targetCh.key, channelName: channelDisplayName(targetCh),
        title: btn.getAttribute('data-rem-title')||'', startMs: reminderStart,
        stopMs: reminderStop, packId: state.activePackId });
      persist(); renderRemindersList(); renderEpgGuide();
      showToast(overlaps.length ? (state.lang==='fa' ? `یادآور ثبت شد؛ هم‌زمان با ${overlaps.slice(0,2).map(r=>r.title || r.channelName || 'برنامه').join('، ')} است.` : `Reminder saved; overlaps ${overlaps.slice(0,2).map(r=>r.title || r.channelName || 'programme').join(', ')}.`) : (state.lang==='fa'?'یادآور ثبت شد':'Reminder saved'), overlaps.length ? 'warn' : 'good');
    }));
  }

  function renderEpgForChannel(channel) {
    const elEpg = document.getElementById('infoEpg');
    if (!elEpg) return;
    if (!state.epg.loaded) {
      elEpg.textContent = state.epg.loading ? (state.lang==='fa'?'در حال دریافت EPG...':'Loading EPG...') : (state.lang==='fa'?'EPG بارگذاری نشده':'EPG not loaded');
      renderCatchupList(channel);
      return;
    }
    const nn = getNowNextForChannel(channel);
    if (!nn || (!nn.now && !nn.next)) { elEpg.textContent = state.lang==='fa' ? 'برنامه‌ای برای این کانال یافت نشد' : 'No EPG data for this channel'; renderCatchupList(channel); return; }
    const fmt = (ms) => { const d=new Date(ms); return d.toLocaleTimeString(state.lang==='fa'?'fa-IR':'en-US',{hour:'2-digit',minute:'2-digit'}); };
    const parts = [];
    if (nn.now) parts.push((state.lang==='fa'?'اکنون: ':'Now: ') + nn.now.t + ' (' + fmt(nn.now.s) + '-' + fmt(nn.now.e) + ')');
    if (nn.next) parts.push((state.lang==='fa'?'بعدی: ':'Next: ') + nn.next.t + ' (' + fmt(nn.next.s) + ')');
    elEpg.textContent = parts.join(' | ');
    renderCatchupList(channel);
  }

  function bindSettingsInspector() {
    const navItems = Array.from(document.querySelectorAll('.settings-nav-item[data-settings-panel]'));
    const panels = Array.from(document.querySelectorAll('.settings-panel[data-settings-panel]'));
    if (!navItems.length || !panels.length) return;
    panels.forEach(panel => {
      if (!panel.id) panel.id = `settings-panel-${panel.getAttribute('data-settings-panel')}`;
    });
    const activatePanel = panelKey => {
      navItems.forEach(button => {
        const active = button.getAttribute('data-settings-panel') === panelKey;
        button.classList.toggle('active', active);
        if (active) {
          button.setAttribute('aria-current', 'page');
          button.setAttribute('aria-controls', `settings-panel-${panelKey}`);
        } else {
          button.removeAttribute('aria-current');
        }
      });
      panels.forEach(panel => panel.classList.toggle('active', panel.getAttribute('data-settings-panel') === panelKey));
    };
    navItems.forEach(button => {
      button.setAttribute('aria-controls', `settings-panel-${button.getAttribute('data-settings-panel')}`);
      button.addEventListener('click', () => {
        const panelKey = button.getAttribute('data-settings-panel');
        activatePanel(panelKey);
        // Small windows can leave the chosen panel below the fold, which looks like nothing happened.
        const panel = document.getElementById(`settings-panel-${panelKey}`);
        if (panel && panel.getBoundingClientRect().top > window.innerHeight * 0.6) panel.scrollIntoView({ block: 'start' });
      });
    });
    const initiallyActive = navItems.find(button => button.classList.contains('active')) || navItems[0];
    activatePanel(initiallyActive.getAttribute('data-settings-panel'));
  }

  function exportRemindersIcs() {
    const result = window.ReminderCalendarPolicy.buildReminderCalendar(state.reminders, {
      nowMs: Date.now(),
      leadSeconds: state.settings.reminderLeadSeconds,
    });
    if (!result.count) {
      showToast(t('remindersIcsEmpty'), 'warn');
      return;
    }
    const date = new Date().toISOString().slice(0, 10);
    downloadBlob(result.text, `4kings-reminders-${date}.ics`, 'text/calendar;charset=utf-8');
    showToast(`${t('remindersIcsDone')} (${result.count})`, 'good');
  }

  function renderRemindersList() {
    const box = document.getElementById('remindersList');
    if (!box) return;
    const items = (state.reminders || []).slice().sort((a,b)=>(a.startMs||0)-(b.startMs||0));
    if (!items.length) { box.innerHTML = `<div class="muted-note">${escapeHtml(state.lang==='fa'?'یادآوری ثبت نشده است.':'No reminders.')}</div>`; return; }
    box.innerHTML = items.map(r => {
      const when = new Date(r.startMs || 0).toLocaleString(state.lang==='fa'?'fa-IR':'en-US');
      const snoozeInfo = Number.isFinite(Number(r.snoozedUntilMs)) && Number(r.snoozedUntilMs) > 0
        ? `<div class="custom-source-url">${escapeHtml(t('reminderSnoozedUntil'))} ${escapeHtml(new Date(r.snoozedUntilMs).toLocaleTimeString(state.lang==='fa'?'fa-IR':'en-US'))}</div>` : '';
      const snoozeButtons = r._fired && !r.snoozedUntilMs
        ? `<button class="btn-secondary btn-small" data-reminder-snooze="5" data-reminder-id="${escapeHtml(r.id)}">${escapeHtml(t('reminderSnooze5m'))}</button><button class="btn-secondary btn-small" data-reminder-snooze="10" data-reminder-id="${escapeHtml(r.id)}">${escapeHtml(t('reminderSnooze10m'))}</button><button class="btn-secondary btn-small" data-reminder-snooze="15" data-reminder-id="${escapeHtml(r.id)}">${escapeHtml(t('reminderSnooze15m'))}</button>` : '';
      const recordButton = recordingIpcAvailable()
        ? `<button class="btn-secondary btn-small${r.record ? ' recording-flag' : ''}" data-reminder-record="${escapeHtml(r.id)}" title="${escapeHtml(t('reminderRecordTitle'))}">${escapeHtml(r.record ? t('reminderRecordOn') : t('reminderRecordOff'))}</button>`
        : '';
      return `<div class="custom-source-row"><div class="custom-source-main"><div class="custom-source-name">${escapeHtml(r.title || '')} — ${escapeHtml(r.channelName || '')}</div><div class="custom-source-url">${escapeHtml(when)}${r.record ? ' · ' + escapeHtml(t('reminderRecordOn')) : ''}</div>${snoozeInfo}</div><div class="hidden-item-actions">${recordButton}${snoozeButtons}<button class="btn-secondary btn-small" data-reminder-del="${escapeHtml(r.id)}">${escapeHtml(state.lang==='fa'?'حذف':'Delete')}</button></div></div>`;
    }).join('');
    box.querySelectorAll('[data-reminder-record]').forEach(btn => btn.addEventListener('click', () => {
      const id = btn.getAttribute('data-reminder-record');
      const reminder = (state.reminders || []).find(item => item.id === id);
      if (!reminder) return;
      if (reminder.record) {
        reminder.record = false;
        scheduledRecordingCancelled.add(id); // an active recording of it should not restart
        if (state.recording.active && state.recording.reminderId === id) stopRecordingSession('user');
      } else {
        reminder.record = true;
        scheduledRecordingCancelled.delete(id);
        scheduledRecordingStarted.delete(id); // allow a later manual enable to start
        scheduledRecordingSkipped.delete(id);
      }
      persist();
      renderRemindersList();
      handleScheduledRecordings();
    }));
    box.querySelectorAll('[data-reminder-snooze]').forEach(btn => btn.addEventListener('click', () => {
      const id = btn.getAttribute('data-reminder-id');
      const reminder = (state.reminders || []).find(item => item.id === id);
      if (!reminder || !reminder._fired) return;
      const snoozed = window.ReminderCalendarPolicy.snoozeReminder(reminder, btn.getAttribute('data-reminder-snooze'));
      if (!snoozed) return;
      Object.assign(reminder, snoozed);
      persist();
      renderRemindersList();
    }));
    box.querySelectorAll('[data-reminder-del]').forEach(btn => btn.addEventListener('click', () => {
      const id = btn.getAttribute('data-reminder-del');
      state.reminders = (state.reminders||[]).filter(x => x.id !== id);
      persist(); renderRemindersList();
    }));
  }

  function updateNotificationPermissionUi() {
    const status = document.getElementById('notificationPermissionStatus');
    const button = document.getElementById('btnEnableNotifications');
    if (!status) return;
    if (!('Notification' in window)) {
      status.textContent = t('notificationsUnsupported');
      if (button) button.disabled = true;
      return;
    }
    const permission = Notification.permission;
    status.textContent = permission === 'granted' ? t('notificationsGranted')
      : permission === 'denied' ? t('notificationsDenied') : t('notificationsDefault');
    if (button) {
      button.disabled = permission === 'granted';
      button.textContent = permission === 'granted' ? t('notificationsGranted') : t('enableNotifications');
    }
  }

  async function requestDesktopNotificationPermission() {
    if (!('Notification' in window)) {
      updateNotificationPermissionUi();
      showToast(t('notificationsUnsupported'), 'warn');
      return false;
    }
    try {
      const permission = Notification.permission === 'default'
        ? await Notification.requestPermission() : Notification.permission;
      updateNotificationPermissionUi();
      if (permission === 'granted') {
        showToast(state.lang === 'fa' ? 'اعلان‌های دسکتاپ فعال شد' : 'Desktop notifications enabled', 'good');
        return true;
      }
      showToast(t('notificationsDenied'), 'warn');
      return false;
    } catch (error) {
      logEvent('warn', 'Notification permission request failed: ' + (error && error.message ? error.message : 'unknown'));
      updateNotificationPermissionUi();
      return false;
    }
  }

  function notifyDesktop(title, body, reminder) {
    if (!('Notification' in window) || Notification.permission !== 'granted') {
      updateNotificationPermissionUi();
      return false;
    }
    try {
      const notification = new Notification(title, { body, icon: '../assets/icon.png' });
      notification.onclick = async () => {
        try { if (window.desktopAPI && window.desktopAPI.showWindow) await window.desktopAPI.showWindow(); } catch (_) {}
        window.focus();
        if (reminder && reminder.channelKey) {
          if (reminder.packId && reminder.packId !== state.activePackId) await selectPack(reminder.packId);
          if (getChannelByKey(reminder.channelKey)) playChannelByKey(reminder.channelKey);
        }
        notification.close();
      };
      return true;
    } catch (error) {
      logEvent('warn', 'Desktop notification failed: ' + (error && error.message ? error.message : 'unknown'));
      return false;
    }
  }

  function checkRemindersDue() {
    const now = Date.now();
    let changed = false;
    for (const r of (state.reminders||[])) {
      const snoozeState = window.ReminderCalendarPolicy.reminderSnoozeState(r, now);
      if (snoozeState === 'waiting') continue;
      if (snoozeState === 'due') {
        r._fired = true;
        delete r.snoozedUntilMs;
        changed = true;
        notifyDesktop('4Kings TV', `${r.channelName || ''}: ${r.title || ''}`, r);
        showToast((state.lang==='fa'?'یادآورِ به‌تعویق‌افتاده: ':'Snoozed reminder: ') + (r.title||r.channelName||''), 'good');
        logEvent('info', 'Snoozed reminder fired: ' + (r.title||'') + ' / ' + (r.channelName||''));
        continue;
      }
      if (snoozeState === 'expired') {
        r._fired = true;
        delete r.snoozedUntilMs;
        changed = true;
        continue;
      }
      if (r._fired) continue;
      const start = Number(r.startMs || 0);
      if (!start) continue;
      const stop = Number(r.stopMs || start + 60000);
      const leadMs = window.ReminderCalendarPolicy.normalizeReminderLeadSeconds(state.settings.reminderLeadSeconds) * 1000;
      // Fire at the configured lead time, or once the app wakes while the programme is still on.
      if (now >= start - leadMs && now <= Math.max(start + 60000, stop)) {
        r._fired = true; changed = true;
        notifyDesktop('4Kings TV', `${r.channelName || ''}: ${r.title || ''}`, r);
        showToast((state.lang==='fa'?'یادآور: ':'Reminder: ') + (r.title||r.channelName||''), 'good');
        logEvent('info', 'Reminder fired: ' + (r.title||'') + ' / ' + (r.channelName||''));
      }
    }
    // drop old reminders
    const before = (state.reminders||[]).length;
    state.reminders = (state.reminders||[]).filter(r => (Number(r.stopMs||r.startMs||0) > now - 6*3600*1000));
    if (changed || state.reminders.length !== before) { persist(); renderRemindersList(); }
    // A reminder flagged for recording keeps its recording inside the programme window.
    handleScheduledRecordings();
  }

  function scanKeywordAlerts() {
    const kws = (state.keywordAlerts||[]).map(x=>String(x||'').trim().toLowerCase()).filter(Boolean);
    if (!kws.length || !state.epg || !state.epg.loaded) return;
    // lightweight: scan now/next of currently filtered channels (not full EPG) to avoid heavy work
    const sample = (state.filteredChannels || state.channels || []).slice(0, 250);
    for (const ch of sample) {
      const nn = getNowNextForChannel(ch);
      const candidates = [nn && nn.now, nn && nn.next].filter(Boolean);
      for (const p of candidates) {
        const hay = String(p.t || '').toLowerCase();
        for (const kw of kws) {
          if (hay.includes(kw)) {
            const id = 'kw|' + kw + '|' + ch.key + '|' + p.s;
            if ((state.reminders||[]).some(r => r.id === id)) continue;
            state.reminders.push({ id, channelKey: ch.key, channelName: channelDisplayName(ch), title: `[${kw}] ${p.t}`, startMs: p.s, stopMs: p.e, packId: state.activePackId });
          }
        }
      }
    }
    state.reminders = (state.reminders||[]).slice(-200);
    persist(); renderRemindersList();
  }

  function renderProfilesUi() {
    const sel = document.getElementById('profileSelect');
    const count = document.getElementById('profilesCount');
    if (count) count.textContent = String((state.profiles||[]).length);
    if (!sel) return;
    sel.innerHTML = (state.profiles||[]).map(p => `<option value="${escapeHtml(p.id)}">${escapeHtml(p.name||p.id)}</option>`).join('');
    sel.value = state.activeProfileId || 'default';
  }

  async function switchActiveProfile(nextId) {
    if (!state.profiles.some(profile => profile.id === nextId) || nextId === state.activeProfileId) return;
    state.profileData[state.activeProfileId] = captureProfileSnapshot();
    if (isPlaybackActive()) stopPlayback();
    const snapshot = state.profileData[nextId] || createEmptyProfileSnapshot();
    for (const field of PROFILE_SCOPED_FIELDS) {
      if (!Object.prototype.hasOwnProperty.call(snapshot, field)) {
        if (field === 'watchHabits') state.watchHabits = {};
        continue;
      }
      if (field === 'volume') {
        const volume = Math.max(0, Math.min(100, Number(snapshot.volume) || 0));
        el.volumeRange.value = String(volume);
        el.video.volume = volume / 100;
        syncMuteButton();
      } else state[field] = snapshot[field];
    }
    state.activeProfileId = nextId;
    state.parentalUnlocked = false;
    normalizeSettings();
    applySettingsToUI();
    applyLanguage();
    applyNetworkPreferencesToDesktop();
    persist();
    renderProfilesUi();
    renderPacks();
    applyFilter();
    renderGroups();
    renderChannelList();
    renderKeywordAlertsUi();
    renderRemindersList();
    renderParentalStatus();
    if (state.nav === 'home') await loadAndShowActivePack(true);
    showToast(state.lang === 'fa' ? 'پروفایل و داده‌های آن فعال شد' : 'Profile data loaded', 'good');
  }

  function renderKeywordAlertsUi() {
    const inp = document.getElementById('keywordAlertInput');
    const st = document.getElementById('keywordAlertsStatus');
    if (inp) inp.value = (state.keywordAlerts||[]).join(', ');
    if (st) st.textContent = (state.keywordAlerts && state.keywordAlerts.length)
      ? ((state.lang==='fa'?'کلیدواژه‌های فعال: ':'Active keywords: ') + state.keywordAlerts.join(', '))
      : (state.lang==='fa'?'کلیدواژه‌ای ثبت نشده.':'No keywords.');
  }

  function renderParentalStatus() {
    const elS = document.getElementById('parentalStatus');
    if (!elS) return;
    const hasPin = !!(state.parentalPinHash && state.parentalPinSalt);
    const locked = !!(state.settings.parentalEnabled && hasPin && !state.parentalUnlocked);
    const parts = [];
    parts.push(state.settings.parentalEnabled ? (state.lang==='fa'?'قفل والدین فعال':'Parental enabled') : (state.lang==='fa'?'قفل والدین غیرفعال':'Parental disabled'));
    parts.push(hasPin ? (state.lang==='fa'?'PIN ثبت شده':'PIN set') : (state.lang==='fa'?'PIN ثبت نشده':'No PIN'));
    parts.push(locked ? (state.lang==='fa'?'وضعیت: قفل':'Status: locked') : (state.lang==='fa'?'وضعیت: باز':'Status: unlocked'));
    parts.push((state.lang==='fa'?'گروه‌های قفل‌شده: ':'Locked groups: ') + Object.keys(state.lockedGroups||{}).length);
    parts.push((state.lang==='fa'?'کانال‌های قفل‌شده: ':'Locked channels: ') + Object.keys(state.lockedChannels||{}).length);
    elS.textContent = parts.join(' | ');
  }

  async function sha256Hex(str) {
    const buf = new TextEncoder().encode(String(str));
    const hash = await crypto.subtle.digest('SHA-256', buf);
    return Array.from(new Uint8Array(hash)).map(b=>b.toString(16).padStart(2,'0')).join('');
  }
  function makeSalt() {
    // The PIN salt protects a hash, so it must come from a cryptographic source.
    const bytes = new Uint8Array(16);
    if (window.crypto && typeof window.crypto.getRandomValues === 'function') {
      window.crypto.getRandomValues(bytes);
      return Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join('');
    }
    // No Web Crypto (should not happen in Electron): fall back to the clock.
    return Date.now().toString(36);
  }

  function refreshFilterOptions() {
    const countries = Array.from(new Set((state.channels||[]).map(c=>String(c.country||'').toLowerCase()).filter(Boolean))).sort();
    const qualities = Array.from(new Set((state.channels||[]).map(c=>String(c.quality||'').toUpperCase()).filter(Boolean)));
    const qOrder = ['4K','FHD','HD','SD'];
    qualities.sort((a,b)=>{ const ia=qOrder.indexOf(a), ib=qOrder.indexOf(b); return (ia===-1?99:ia)-(ib===-1?99:ib) || a.localeCompare(b); });
    if (el.countryFilterSelect) {
      const cur = state.countryFilter || '__all__';
      el.countryFilterSelect.innerHTML = `<option value="__all__">${state.lang==='fa'?'همه کشورها':'All countries'}</option>` + countries.map(c=>`<option value="${escapeHtml(c)}">${escapeHtml(c.toUpperCase())}</option>`).join('');
      el.countryFilterSelect.value = countries.includes(cur) ? cur : '__all__';
    }
    if (el.qualityFilterSelect) {
      const cur = state.qualityFilter || '__all__';
      el.qualityFilterSelect.innerHTML = `<option value="__all__">${state.lang==='fa'?'همه کیفیت‌ها':'All quality'}</option>` + qualities.map(q=>`<option value="${escapeHtml(q)}">${escapeHtml(q)}</option>`).join('');
      el.qualityFilterSelect.value = qualities.includes(cur) ? cur : '__all__';
    }
  }

  function showNumberJumpOsd(text) {
    let osd = document.getElementById('numberJumpOsd');
    if (!osd) {
      osd = document.createElement('div'); osd.id='numberJumpOsd'; osd.className='number-jump-osd';
      const wrap = document.getElementById('playerVideoWrap');
      (wrap || document.body).appendChild(osd);
    }
    osd.textContent = text;
    osd.style.display = 'block';
    clearTimeout(osd._timer);
    osd._timer = setTimeout(()=>{ osd.style.display='none'; }, 1600);
  }

  function commitNumberJump() {
    const buf = String(state.numberJumpBuffer || '').trim()
      .replace(/[\u06f0-\u06f9]/g, d => String(d.charCodeAt(0) - 0x06f0))
      .replace(/[\u0660-\u0669]/g, d => String(d.charCodeAt(0) - 0x0660));
    state.numberJumpBuffer = '';
    if (!buf) return;
    const n = parseInt(buf, 10);
    if (!Number.isFinite(n)) return;
    // Channels without their own number are listed by position, so that number must work too.
    const ch = state.channels.find(c => Number.isFinite(c.number) && c.number === n) ||
      state.channels.find(c => !Number.isFinite(c.number) && Number.isFinite(c.sortOrder) && c.sortOrder + 1 === n) ||
      state.filteredChannels.find((c, index) => !Number.isFinite(c.number) && !Number.isFinite(c.sortOrder) && index + 1 === n);
    if (ch) {
      showToast((state.lang==='fa'?'رفتن به کانال ':'Go to CH ') + n, 'good');
      playChannelByKey(ch.key);
    } else {
      showToast((state.lang==='fa'?'کانال پیدا نشد: ':'Channel not found: ') + n, 'error');
    }
  }

  function bindAndroidParityFeatures() {
    if (el.viewModeSelect) el.viewModeSelect.addEventListener('change', () => {
      state.settings.viewMode = el.viewModeSelect.value || 'list';
      persist(); applySettingsToUI(); renderChannelList();
    });
    if (el.countryFilterSelect) el.countryFilterSelect.addEventListener('change', () => { state.countryFilter = el.countryFilterSelect.value || '__all__'; persist(); applyFilter(); renderChannelList(); });
    if (el.qualityFilterSelect) el.qualityFilterSelect.addEventListener('change', () => { state.qualityFilter = el.qualityFilterSelect.value || '__all__'; persist(); applyFilter(); renderChannelList(); });
    const syncFilterChecks = () => {
      if (el.filterOnlyEpg) state.settings.onlyWithEpg = !!el.filterOnlyEpg.checked;
      if (el.filterOnlyBackup) state.settings.onlyWithBackup = !!el.filterOnlyBackup.checked;
      if (el.filterHideGeo) state.settings.hideGeoBlocked = !!el.filterHideGeo.checked;
      normalizeSettings(); applySettingsToUI(); persist(); applyFilter(); renderChannelList();
    };
    if (el.filterOnlyEpg) el.filterOnlyEpg.addEventListener('change', syncFilterChecks);
    if (el.filterOnlyBackup) el.filterOnlyBackup.addEventListener('change', syncFilterChecks);
    if (el.filterHideGeo) el.filterHideGeo.addEventListener('change', syncFilterChecks);
    if (el.filterFavoritesOnly) el.filterFavoritesOnly.addEventListener('change', () => {
      state.favoritesOnly = !!el.filterFavoritesOnly.checked;
      persist(); applyFilter(); renderGroups(); renderChannelList();
    });

    if (el.btnEpgGuide) el.btnEpgGuide.addEventListener('click', () => { if (el.epgGuidePanel) el.epgGuidePanel.style.display = 'block'; renderEpgGuide(); });
    const btnLoadLocalEpg = document.getElementById('btnLoadLocalEpg');
    if (btnLoadLocalEpg) btnLoadLocalEpg.addEventListener('click', async () => {
      if (!window.desktopAPI || !window.desktopAPI.openEpgFile) return;
      if (state.epg && state.epg.loading) {
        showToast(state.lang === 'fa' ? 'لطفاً تا پایان دریافت EPG صبر کنید' : 'Wait for the current EPG load to finish', 'warn');
        return;
      }
      btnLoadLocalEpg.disabled = true;
      try {
        const result = await window.desktopAPI.openEpgFile(getRegisteredImportExtensions('xmltv'));
        if (result && !result.canceled && result.content) {
          const loaded = await fetchEpg(result.content, result.name || 'local XMLTV', true);
          showToast(loaded
            ? (state.lang === 'fa' ? 'EPG محلی بارگذاری شد' : 'Local EPG loaded')
            : t('epgImportFailed'), loaded ? 'good' : 'error');
        }
      } catch (error) {
        showToast((state.lang === 'fa' ? 'خطای EPG: ' : 'EPG error: ') + String(error && error.message || error), 'error');
      } finally { btnLoadLocalEpg.disabled = false; }
    });
    if (el.epgGuideScope) el.epgGuideScope.addEventListener('change', renderEpgGuide);
    if (el.epgGuideSearch) el.epgGuideSearch.addEventListener('input', debounce(renderEpgGuide, 180));
    if (el.epgGuideNowOnly) el.epgGuideNowOnly.addEventListener('change', renderEpgGuide);
    if (el.btnCloseEpgGuide) el.btnCloseEpgGuide.addEventListener('click', () => { if (el.epgGuidePanel) el.epgGuidePanel.style.display = 'none'; });
    if (el.btnNumberJump) el.btnNumberJump.addEventListener('click', async () => {
      const v = await promptText(state.lang==='fa'?'شماره کانال:':'Channel number:', state.numberJumpBuffer || '', 'numeric');
      if (v === null) return; state.numberJumpBuffer = String(v).trim(); commitNumberJump();
    });

    // Parental / profile / alerts
    const setPinBtn = document.getElementById('btnSetPin');
    const unlockBtn = document.getElementById('btnUnlockParental');
    const clearPinBtn = document.getElementById('btnClearPin');
    if (setPinBtn) setPinBtn.addEventListener('click', async () => {
      if (isParentalControlLocked()) { showParentalPinRequired(); return; }
      const inp = document.getElementById('parentalPinInput');
      const pin = String(inp && inp.value || '').trim();
      if (!/^\d{4}$/.test(pin)) { showToast(state.lang==='fa'?'PIN باید ۴ رقم باشد':'PIN must be 4 digits', 'error'); return; }
      state.parentalPinSalt = makeSalt();
      state.parentalPinHash = await sha256Hex(state.parentalPinSalt + ':' + pin);
      state.settings.parentalEnabled = true;
      state.parentalUnlocked = true;
      const pe = document.getElementById('settingParentalEnabled'); if (pe) pe.checked = true;
      persist(); renderParentalStatus();
      showToast(state.lang==='fa'?'PIN ذخیره شد':'PIN saved', 'good');
    });
    if (unlockBtn) unlockBtn.addEventListener('click', async () => {
      if (!state.parentalPinHash) { state.parentalUnlocked = true; renderParentalStatus(); return; }
      const inp = document.getElementById('parentalPinInput');
      const pin = String(inp && inp.value || '').trim();
      if (!/^\d{4}$/.test(pin)) { showToast(state.lang==='fa'?'PIN را وارد کنید':'Enter PIN', 'error'); return; }
      const h = await sha256Hex((state.parentalPinSalt||'') + ':' + pin);
      if (h === state.parentalPinHash) { state.parentalUnlocked = true; renderParentalStatus(); showToast(state.lang==='fa'?'باز شد':'Unlocked', 'good'); }
      else showToast(state.lang==='fa'?'PIN اشتباه است':'Wrong PIN', 'error');
    });
    if (clearPinBtn) clearPinBtn.addEventListener('click', () => {
      if (isParentalControlLocked()) { showParentalPinRequired(); return; }
      state.parentalPinHash = ''; state.parentalPinSalt = ''; state.parentalUnlocked = false; state.settings.parentalEnabled = false;
      const pe = document.getElementById('settingParentalEnabled'); if (pe) pe.checked = false;
      persist(); renderParentalStatus(); showToast(state.lang==='fa'?'PIN حذف شد':'PIN cleared', 'good');
    });

    const btnAddProfile = document.getElementById('btnAddProfile');
    const btnRenameProfile = document.getElementById('btnRenameProfile');
    const btnDeleteProfile = document.getElementById('btnDeleteProfile');
    const profileSelect = document.getElementById('profileSelect');
    if (profileSelect) profileSelect.addEventListener('change', () => { switchActiveProfile(profileSelect.value).catch(() => {}); });
    if (btnAddProfile) btnAddProfile.addEventListener('click', async () => {
      if ((state.profiles || []).length >= 10) { showToast(state.lang === 'fa' ? 'حداکثر ۱۰ پروفایل مجاز است' : 'Up to 10 profiles are supported', 'warn'); return; }
      const name = await promptText(state.lang==='fa'?'نام پروفایل:':'Profile name:', 'Profile ' + ((state.profiles||[]).length+1));
      if (!name || !name.trim()) return;
      const id = 'p_' + Date.now().toString(36);
      state.profiles.push({id, name: name.trim()});
      state.profileData[id] = createEmptyProfileSnapshot();
      persist(); renderProfilesUi();
      switchActiveProfile(id).catch(() => {});
    });
    if (btnRenameProfile) btnRenameProfile.addEventListener('click', async () => {
      const p = (state.profiles||[]).find(x=>x.id===state.activeProfileId); if(!p) return;
      const name = await promptText(state.lang==='fa'?'نام جدید:':'New name:', p.name); if(name===null) return; p.name = String(name).trim()||p.name; persist(); renderProfilesUi();
    });
    if (btnDeleteProfile) btnDeleteProfile.addEventListener('click', async () => {
      if ((state.profiles||[]).length <= 1) return;
      const removedId = state.activeProfileId;
      const nextId = state.profiles.find(profile => profile.id !== removedId).id;
      await switchActiveProfile(nextId);
      state.profiles = state.profiles.filter(profile => profile.id !== removedId);
      delete state.profileData[removedId];
      persist(); renderProfilesUi();
    });

    const btnSaveKeywords = document.getElementById('btnSaveKeywords');
    if (btnSaveKeywords) btnSaveKeywords.addEventListener('click', () => {
      const inp = document.getElementById('keywordAlertInput');
      const raw = String(inp && inp.value || '');
      state.keywordAlerts = raw.split(',').map(x=>x.trim()).filter(Boolean).slice(0,50);
      persist(); renderKeywordAlertsUi(); scanKeywordAlerts();
      showToast(state.lang==='fa'?'کلیدواژه‌ها ذخیره شد':'Keywords saved', 'good');
    });
    const btnEnableNotifications = document.getElementById('btnEnableNotifications');
    if (btnEnableNotifications) btnEnableNotifications.addEventListener('click', requestDesktopNotificationPermission);
    const btnExportRemindersIcs = document.getElementById('btnExportRemindersIcs');
    if (btnExportRemindersIcs) btnExportRemindersIcs.addEventListener('click', exportRemindersIcs);
    const btnClearReminders = document.getElementById('btnClearReminders');
    if (btnClearReminders) btnClearReminders.addEventListener('click', () => { state.reminders = []; persist(); renderRemindersList(); });

    // periodic reminder/alert checks
    setInterval(checkRemindersDue, 30000);
    setInterval(scanKeywordAlerts, 10*60*1000);
    // initial render
    renderProfilesUi(); renderKeywordAlertsUi(); renderParentalStatus(); renderRemindersList();

    // numeric channel jump
    document.addEventListener('keydown', (e) => {
      const tag = (e.target && e.target.tagName) ? e.target.tagName.toLowerCase() : '';
      const typing = ['input', 'textarea', 'select'].includes(tag) || (e.target && e.target.isContentEditable);
      if (typing || e.ctrlKey || e.metaKey || e.altKey || isAppDialogOpen() || (el.keyboardShortcutsModal && el.keyboardShortcutsModal.classList.contains('show'))) return;
      if (/^[0-9]$/.test(e.key)) {
        state.numberJumpBuffer = String(state.numberJumpBuffer||'') + e.key;
        showNumberJumpOsd('CH ' + state.numberJumpBuffer);
        clearTimeout(state.numberJumpTimer);
        state.numberJumpTimer = setTimeout(commitNumberJump, 1500);
      }
    });
  }

  function bindExtraFeatures() {
    bindSettingsInspector();
    bindAndroidParityFeatures();
    if (el.navSettings) el.navSettings.addEventListener('click', showSettings);

    if (el.sortSelect) {
      el.sortSelect.addEventListener('change', () => {
        state.sortBy = el.sortSelect.value || 'default';
        persist();
        applyFilter();
        renderChannelList();
      });
    }

    if (el.qualitySelect) {
      el.qualitySelect.addEventListener('change', () => {
        if (!hlsInstance) return;
        const v = el.qualitySelect.value;
        hlsInstance.currentLevel = (v === 'auto') ? -1 : Number(v);
      });
    }
    if (el.channelPlaybackEngineSelect) {
      el.channelPlaybackEngineSelect.addEventListener('change', () => {
        const channelKey = state.playing.channelKey || state.selectedChannelKey;
        if (!channelKey) return;
        if (el.channelPlaybackEngineSelect.value === 'default') {
          state.settings.playbackEnginesByChannel = window.ChannelPlaybackEnginePolicy.clearEngineForChannel(
            state.settings.playbackEnginesByChannel,
            channelKey,
          );
        } else {
          state.settings.playbackEnginesByChannel = window.ChannelPlaybackEnginePolicy.setEngineForChannel(
            state.settings.playbackEnginesByChannel,
            channelKey,
            el.channelPlaybackEngineSelect.value,
          );
        }
        applyChannelPlaybackEngineChoice();
        persist();
        if (state.playing.channelKey === channelKey && state.playing.activeEngine && state.playing.activeEngine !== 'stopped') {
          playChannelByKey(channelKey, { forceRestart: true });
        }
      });
    }
    if (el.videoFitSelect) {
      el.videoFitSelect.addEventListener('change', () => {
        const channelKey = state.playing.channelKey || state.selectedChannelKey;
        if (el.videoFitSelect.value === 'default') {
          state.settings.videoFitByChannel = window.VideoFitPolicy.clearVideoFitModeForChannel(
            state.settings.videoFitByChannel,
            channelKey,
          );
        } else {
          state.settings.videoFitByChannel = window.VideoFitPolicy.setVideoFitModeForChannel(
            state.settings.videoFitByChannel,
            channelKey,
            el.videoFitSelect.value,
          );
        }
        applyVideoFitForCurrentChannel();
        persist();
      });
    }
    if (el.audioTrackSelect) {
      el.audioTrackSelect.addEventListener('change', () => {
        const v = Number(el.audioTrackSelect.value);
        const channelKey = state.playing.channelKey || state.selectedChannelKey;
        if (v < 0) {
          state.settings.audioLanguagesByChannel = window.SubtitleTrackPolicy.clearSubtitleLanguageForChannel(
            state.settings.audioLanguagesByChannel,
            channelKey,
          );
          persist();
          applyPreferredTrackLanguages(hlsInstance);
          return;
        }
        const tracks = hlsInstance ? (hlsInstance.audioTracks || []) : nativeAudioTracks();
        const track = tracks[v];
        if (!track) return;
        if (hlsInstance) hlsInstance.audioTrack = v;
        else setNativeAudioTrack(v);
        state.settings.audioLanguagesByChannel = window.SubtitleTrackPolicy.setSubtitleLanguageForChannel(
          state.settings.audioLanguagesByChannel,
          channelKey,
          track.lang || track.language || track.name || track.label || 'off',
        );
        persist();
      });
    }
    if (el.subtitleTrackSelect) {
      el.subtitleTrackSelect.addEventListener('change', () => applySubtitleTrackSelection(el.subtitleTrackSelect.value, true));
    }
    if (el.btnLoadSubtitle && el.subtitleFileInput) {
      el.btnLoadSubtitle.addEventListener('click', () => el.subtitleFileInput.click());
      el.subtitleFileInput.addEventListener('change', async event => {
        const file = event.target.files && event.target.files[0];
        if (file) await loadExternalSubtitleFile(file);
        event.target.value = '';
      });
    }
    if (el.btnKeyboardHelp) el.btnKeyboardHelp.addEventListener('click', () => setKeyboardShortcutsOpen(true));
    if (el.keyboardShortcutsBackdrop) el.keyboardShortcutsBackdrop.addEventListener('click', () => setKeyboardShortcutsOpen(false));
    if (el.keyboardShortcutsClose) el.keyboardShortcutsClose.addEventListener('click', () => setKeyboardShortcutsOpen(false));
    if (el.btnResetKeyboardShortcuts) el.btnResetKeyboardShortcuts.addEventListener('click', resetKeyboardShortcuts);
    if (el.keyboardShortcutsModal) {
      el.keyboardShortcutsModal.querySelectorAll('[data-shortcut-action]').forEach(button => {
        button.addEventListener('click', () => beginKeyboardShortcutRecording(button.getAttribute('data-shortcut-action')));
      });
      document.addEventListener('keydown', handleKeyboardShortcutRecording, true);
    }
    if (el.video) {
      el.video.addEventListener('loadedmetadata', () => {
        if (!hlsInstance) {
          populateAudioTracks(null);
          applyPreferredTrackLanguages(null);
          populateNativeSubtitleTracks();
        }
        applySubtitleDelayToTracks();
        updatePlayStatsFromNativeVideo();
      });
      el.video.addEventListener('progress', updatePlayStatsFromNativeVideo);
      const audioTracks = el.video.audioTracks;
      if (audioTracks && typeof audioTracks.addEventListener === 'function') {
        const refreshNativeAudioTracks = () => {
          if (hlsInstance) return;
          populateAudioTracks(null);
          const selected = nativeAudioTracks().findIndex(track => track.enabled);
          if (el.audioTrackSelect) el.audioTrackSelect.value = String(selected);
        };
        audioTracks.addEventListener('addtrack', refreshNativeAudioTracks);
        audioTracks.addEventListener('removetrack', refreshNativeAudioTracks);
        audioTracks.addEventListener('change', refreshNativeAudioTracks);
      }
      const textTracks = el.video.textTracks;
      if (textTracks && typeof textTracks.addEventListener === 'function') {
        textTracks.addEventListener('addtrack', event => {
          attachNativeSubtitleTrackEvents(event && event.track);
          if (!hlsInstance) populateNativeSubtitleTracks();
          applySubtitleDelayToTracks();
        });
        textTracks.addEventListener('change', () => {
          if (hlsInstance || !el.subtitleTrackSelect) return;
          const entries = nativeSubtitleTracks();
          const selected = entries.find(entry => entry.track.mode === 'showing');
          el.subtitleTrackSelect.value = selected
            ? (selected.track === (externalSubtitleElement && externalSubtitleElement.track) ? 'external' : `native:${selected.nativeIndex}`)
            : 'off';
        });
      }
    }
    const subtitleSizeControl = document.getElementById('settingSubtitleSize');
    if (subtitleSizeControl) subtitleSizeControl.addEventListener('change', () => {
      state.settings.subtitleSize = window.SubtitleTrackPolicy.normalizeSubtitleSize(subtitleSizeControl.value);
      updateChannelSubtitleSizeControl();
      applySubtitleStyle();
      persist();
    });
    if (el.settingChannelSubtitleSize) el.settingChannelSubtitleSize.addEventListener('change', () => {
      const channelKey = currentSubtitleDelayChannelKey();
      if (!channelKey) return;
      if (el.settingChannelSubtitleSize.value === 'default') {
        state.settings.subtitleSizesByChannel = window.SubtitleTrackPolicy.clearSubtitleSizeForChannel(
          state.settings.subtitleSizesByChannel,
          channelKey,
        );
      } else {
        state.settings.subtitleSizesByChannel = window.SubtitleTrackPolicy.setSubtitleSizeForChannel(
          state.settings.subtitleSizesByChannel,
          channelKey,
          el.settingChannelSubtitleSize.value,
        );
      }
      updateChannelSubtitleSizeControl();
      applySubtitleStyle();
      persist();
    });
    const subtitleDelayControl = document.getElementById('settingSubtitleDelay');
    if (subtitleDelayControl) subtitleDelayControl.addEventListener('input', () => {
      const delay = window.SubtitleTrackPolicy.normalizeSubtitleDelay(subtitleDelayControl.value);
      const output = document.getElementById('settingSubtitleDelayValue');
      if (output) output.value = `${delay} ms`;
      state.settings.subtitleDelayMs = delay;
      updateChannelSubtitleDelayControl();
      applySubtitleDelayToTracks();
    });
    if (el.settingChannelSubtitleDelay) {
      el.settingChannelSubtitleDelay.addEventListener('input', () => {
        const channelKey = currentSubtitleDelayChannelKey();
        if (!channelKey) return;
        const delay = window.SubtitleTrackPolicy.normalizeSubtitleDelay(el.settingChannelSubtitleDelay.value);
        state.settings.subtitleDelayByChannel = window.SubtitleTrackPolicy.setSubtitleDelayForChannel(
          state.settings.subtitleDelayByChannel,
          channelKey,
          delay,
        );
        updateChannelSubtitleDelayControl();
        applySubtitleDelayToTracks();
      });
      el.settingChannelSubtitleDelay.addEventListener('change', persist);
    }
    if (el.btnResetChannelSubtitleDelay) el.btnResetChannelSubtitleDelay.addEventListener('click', () => {
      const channelKey = currentSubtitleDelayChannelKey();
      if (!channelKey) return;
      state.settings.subtitleDelayByChannel = window.SubtitleTrackPolicy.clearSubtitleDelayForChannel(
        state.settings.subtitleDelayByChannel,
        channelKey,
      );
      updateChannelSubtitleDelayControl();
      applySubtitleDelayToTracks();
      persist();
    });
    if (el.btnAudioOnly) el.btnAudioOnly.addEventListener('click', toggleAudioOnly);
    if (el.btnAlwaysOnTop) el.btnAlwaysOnTop.addEventListener('click', toggleAlwaysOnTop);
    if (el.btnMiniPlayer) el.btnMiniPlayer.addEventListener('click', toggleMiniPlayer);
    if (el.btnOpenVlc) el.btnOpenVlc.addEventListener('click', openCurrentInVlc);
    if (el.btnHealthCheck) el.btnHealthCheck.addEventListener('click', healthCheckCurrentChannel);
    if (el.btnCheckCodecSupport) el.btnCheckCodecSupport.addEventListener('click', checkLocalCodecCapabilities);

    const bindSetting = (node, key, transform) => {
      if (!node) return;
      node.addEventListener('change', () => {
        let val = node.type === 'checkbox' ? node.checked : node.value;
        if (transform) val = transform(val);
        state.settings[key] = val;
        persist();
        applySettingsToUI();
      });
    };
    bindSetting(el.settingTheme, 'theme');
    bindSetting(el.settingAccent, 'accent');
    bindSetting(el.settingFontSize, 'fontSize');
    bindSetting(el.settingCompact, 'compact');
    bindSetting(el.settingBuffer, 'buffer');
    bindSetting(el.settingPlaybackEngine, 'playbackEngine', value => window.PlaybackEnginePolicy
      ? window.PlaybackEnginePolicy.normalizeEnginePreference(value)
      : (['auto', 'libvlc', 'browser'].includes(String(value)) ? String(value) : 'auto'));
    bindSetting(el.settingVideoFitDefault, 'videoFitMode', value => window.VideoFitPolicy.normalizeVideoFitMode(value));
    bindSetting(el.settingDefaultVolume, 'defaultVolume', value => window.ChannelVolumePolicy.normalizeVolume(value));
    bindSetting(el.settingAutoNextMirror, 'autoFailover');
    bindSetting(el.settingResume, 'resume');
    bindSetting(el.settingLowData, 'lowData');
    bindSetting(el.settingAutoRefresh, 'autoRefreshHours', (v) => Number(v));
    bindSetting(document.getElementById('settingNotifyPlaylistChanges'), 'notifyPlaylistChanges');
    if (el.settingShowHidden) {
      el.settingShowHidden.addEventListener('change', () => {
        state.settings.showHidden = !!el.settingShowHidden.checked;
        persist(); applySettingsToUI(); applyFilter(); renderChannelList();
      });
    }

    if (el.btnHideChannel) el.btnHideChannel.addEventListener('click', () => {
      const key = state.selectedChannelKey || state.playing.channelKey;
      if (!key) return;
      state.hiddenChannels[key] = !state.hiddenChannels[key];
      if (!state.hiddenChannels[key]) delete state.hiddenChannels[key];
      persist();
      applyFilter();
      renderChannelList();
      renderHiddenChannelsList();
      logEvent('info', (state.hiddenChannels[key] ? 'Hidden channel: ' : 'Unhidden channel: ') + key);
      showToast(state.hiddenChannels[key] ? (state.lang==='fa'?'کانال پنهان شد':'Channel hidden') : (state.lang==='fa'?'کانال نمایش داده شد':'Channel unhidden'), 'good');
    });

    if (el.btnPinChannel) el.btnPinChannel.addEventListener('click', () => {
      const key = state.selectedChannelKey || state.playing.channelKey;
      const ch = getChannelByKey(key);
      if (!ch) return;
      // Same pin state as the channel menu, so both controls always agree.
      state.pinnedChannels = state.pinnedChannels || {};
      const pinned = !state.pinnedChannels[key];
      if (pinned) state.pinnedChannels[key] = true;
      else delete state.pinnedChannels[key];
      persist();
      if (state.nav === 'favorites') showFavorites();
      else { applyFilter(); renderChannelList(); }
      showToast(pinned ? (state.lang==='fa'?'پین شد':'Pinned') : (state.lang==='fa'?'پین برداشته شد':'Unpinned'), 'good');
    });
    if (el.btnUnhideAll) el.btnUnhideAll.addEventListener('click', () => {
      state.hiddenChannels = {};
      persist(); applyFilter(); renderChannelList(); renderSettings();
      showToast(state.lang==='fa'?'همه کانال‌ها نمایش داده شدند':'All channels unhidden', 'good');
    });
    if (el.btnClearRecent) el.btnClearRecent.addEventListener('click', () => {
      state.recent = [];
      persist(); if (state.nav === 'recent') showRecent();
      showToast(state.lang==='fa'?'لیست اخیر پاک شد':'Recent cleared', 'good');
    });
    if (el.btnClearFavorites) el.btnClearFavorites.addEventListener('click', () => {
      state.favorites = {};
      persist();
      applyFilter(); renderGroups(); renderChannelList();
      renderPacks();
      if (el.btnFavorite) { el.btnFavorite.textContent = '☆'; el.btnFavorite.classList.remove('fav-on'); }
      if (el.favCount) el.favCount.textContent = '0';
      if (state.nav === 'favorites') showFavorites();
      showToast(state.lang==='fa'?'علاقه‌مندی‌ها پاک شد':'Favorites cleared', 'good');
    });

    if (el.btnCopyDiag) el.btnCopyDiag.addEventListener('click', copyDiagnostics);
    if (el.btnClearDiag) el.btnClearDiag.addEventListener('click', () => {
      state.logs = [];
      state.lastError = '';
      renderDiagLog();
      showToast(state.lang==='fa' ? 'لاگ پاک شد' : 'Log cleared', 'good');
    });

    async function testRepositoryConnection() {
      const button = document.getElementById('btnTestRepository');
      if (state.repositoryTest && state.repositoryTest.running) return;
      if (button) button.disabled = true;
      state.repositoryTest = { running: true, diagnostics: [] };
      renderPlaylistSyncStatus();
      const diagnostics = [];
      const candidates = candidateUrls('publication.json');
      for (const source of ['pages', 'raw']) {
        const url = candidates.find(candidate => repositoryRequestFromUrl(candidate)?.source === source);
        if (!url) continue;
        try {
          const request = await fetchTextRequest(`${url}?_refresh=${Date.now()}`, MANIFEST_REQUEST_TIMEOUT_MS, 'connection-test');
          const parsed = JSON.parse(request.text);
          if (!parsed || parsed.schema_version !== 1 || typeof parsed.revision !== 'string' || !parsed.files) {
            diagnostics.push(repositoryDiagnostic('connection-test', source, 'invalid', 200, request.diagnostic && request.diagnostic.elapsedMs));
          } else diagnostics.push(request.diagnostic || repositoryDiagnostic('connection-test', source, 'ok', 200, 0));
        } catch (error) {
          if (error && Array.isArray(error.repositoryDiagnostics)) diagnostics.push(...error.repositoryDiagnostics);
          else diagnostics.push(repositoryDiagnostic('connection-test', source, 'network', 0, 0));
        }
      }
      state.repositoryTest = { running: false, at: Date.now(), diagnostics: diagnostics.slice(-4) };
      if (button) button.disabled = false;
      renderPlaylistSyncStatus();
      const succeeded = diagnostics.some(item => item.kind === 'ok');
      logEvent(succeeded ? 'info' : 'warn', succeeded ? 'Repository metadata connection test completed' : 'Repository metadata connection test failed');
      showToast(succeeded
        ? (state.lang === 'fa' ? 'آزمون مخزن: دست‌کم یک مسیر پاسخ داد.' : 'Repository test: at least one endpoint responded.')
        : (state.lang === 'fa' ? 'آزمون مخزن ناموفق بود؛ جزئیات در وضعیت اتصال است.' : 'Repository test failed; see connection status for details.'), succeeded ? 'good' : 'warn');
    }

    async function refreshChannelsFromRepo() {
      showToast(state.lang==='fa' ? 'در حال دریافت آخرین نسخه کانال‌ها از مخزن...' : 'Refreshing channels from repo...', 'good');
      try {
        state.packCache.clear();
        await refreshBuildMeta();
        if (state.nav === 'home') {
          await loadAndShowActivePack(true);
        } else {
          const pack = getActivePack();
          const generation = state.packLoadGeneration;
          try { await loadPack(pack, { force: true, generation }); }
          catch (error) {
            if (generation === state.packLoadGeneration) {
              state.playlistSync = { ...(state.playlistSync || {}), kind: 'error', packId: pack.id,
                attemptedAt: Date.now(), error: summarizePlaylistLoadError(error), verifiedCount: 0, fileCount: 0,
                diagnostics: compactRepositoryDiagnostics(error.repositoryDiagnostics || []) };
              renderPlaylistSyncStatus();
            }
          }
          if (generation !== state.packLoadGeneration) return;
        }
        renderSettings();
        if (state.playlistSync && ['online', 'online-degraded', 'custom-source', 'local-file'].includes(state.playlistSync.kind)) {
          const degraded = state.playlistSync.kind === 'online-degraded';
          showToast(degraded
            ? (state.lang === 'fa' ? 'فهرست اصلی به‌روز شد؛ بعضی آینه‌ها دریافت نشدند.' : 'Main playlist updated; some mirrors could not be fetched.')
            : (state.lang==='fa' ? 'کانال‌ها با موفقیت بروزرسانی شد' : 'Channels refreshed successfully'), degraded ? 'warn' : 'good');
        } else {
          showToast(state.lang==='fa' ? 'نسخهٔ تازه دریافت نشد؛ فهرست قبلی یا کش حفظ شد.' : 'No new online version was applied; the current or cached list was kept.', 'warn');
        }
      } catch (e) {
        showToast(state.lang==='fa' ? 'بروزرسانی کانال‌ها ناموفق بود' : 'Channel refresh failed', 'error');
      }
    }

    if (el.btnSyncNow) el.btnSyncNow.addEventListener('click', async () => {
      await refreshChannelsFromRepo();
    });
    const btnRefreshChannels = document.getElementById('btnRefreshChannels');
    if (btnRefreshChannels) btnRefreshChannels.addEventListener('click', refreshChannelsFromRepo);
    const btnTestRepository = document.getElementById('btnTestRepository');
    if (btnTestRepository) btnTestRepository.addEventListener('click', testRepositoryConnection);
    const btnShowBuildChanges = document.getElementById('btnShowBuildChanges');
    if (btnShowBuildChanges) btnShowBuildChanges.addEventListener('click', showLatestBuildChanges);
    const btnRefreshEpg = document.getElementById('btnRefreshEpg');
    if (btnRefreshEpg) btnRefreshEpg.addEventListener('click', async () => {
      if (!state.epg.loading) state.epg.lastFetch = 0;
      showToast(state.lang==='fa'?'در حال دریافت EPG...':'Fetching EPG...', 'good');
      if (state.epg.loading) return;
      // Skips the disk cache; the current guide stays in place until a new one is parsed.
      const updated = await fetchEpg('', '', true);
      if (!updated) showToast(state.lang==='fa'?'دریافت EPG ناموفق بود':'Could not refresh the EPG', 'bad');
    });
    if (el.btnClearCache) el.btnClearCache.addEventListener('click', async () => {
      state.packCache.clear();
      await clearPackTextCache();
      logEvent('info', 'Cache cleared');
      showToast(t('cacheCleared'), 'good');
    });
    if (el.btnExportData) el.btnExportData.addEventListener('click', exportData);
    if (el.btnExportFavoritesM3u) el.btnExportFavoritesM3u.addEventListener('click', exportFavoritesM3u);
    if (el.btnExportFavoritesShared) el.btnExportFavoritesShared.addEventListener('click', exportFavoritesShared);
    if (el.btnExportEncryptedData) el.btnExportEncryptedData.addEventListener('click', exportEncryptedData);
    const encryptedContinue = document.getElementById('encryptedBackupContinue');
    const encryptedCancel = document.getElementById('encryptedBackupCancel');
    const encryptedBackdrop = document.getElementById('encryptedBackupBackdrop');
    if (encryptedContinue) encryptedContinue.addEventListener('click', confirmEncryptedBackupPrompt);
    if (encryptedCancel) encryptedCancel.addEventListener('click', () => resolveEncryptedBackupPrompt(null));
    if (encryptedBackdrop) encryptedBackdrop.addEventListener('click', () => resolveEncryptedBackupPrompt(null));
    ['encryptedBackupPassword','encryptedBackupConfirm'].forEach(id => {
      const input = document.getElementById(id);
      if (input) input.addEventListener('keydown', event => {
        if (event.key === 'Enter') confirmEncryptedBackupPrompt();
        if (event.key === 'Escape') resolveEncryptedBackupPrompt(null);
      });
    });
    if (el.btnImportData && el.importDataFile) {
      el.btnImportData.addEventListener('click', () => el.importDataFile.click());
      el.importDataFile.addEventListener('change', async (e) => {
        const f = e.target.files && e.target.files[0];
        if (f) await importDataFile(f);
        e.target.value = '';
      });
    }
    const importManifestButton = document.getElementById('btnImportAdapterManifest');
    const importManifestInput = document.getElementById('importAdapterManifestFile');
    if (importManifestButton && importManifestInput) {
      importManifestButton.addEventListener('click', () => importManifestInput.click());
      importManifestInput.addEventListener('change', async event => {
        const file = event.target.files && event.target.files[0];
        if (file) await importAdapterManifestFile(file);
        event.target.value = '';
      });
    }
    if (el.btnCheckUpdate) el.btnCheckUpdate.addEventListener('click', checkForUpdate);
    if (el.btnOpenUpdate) el.btnOpenUpdate.addEventListener('click', () => {
      if (state.updateInfo && state.updateInfo.verifiedDownloadAvailable) downloadAndInstallUpdate();
      else openExternal((state.updateInfo && state.updateInfo.url) || 'https://github.com/4kings6114/IPTV/releases?q=Windows&expanded=true');
    });
    if (el.btnApplySettings) el.btnApplySettings.addEventListener('click', () => {
      const wasPlaybackActive = isPlaybackActive();
      // Read current control values (in case)
      if (el.settingTheme) state.settings.theme = el.settingTheme.value;
      if (el.settingAccent) state.settings.accent = el.settingAccent.value;
      if (el.settingFontSize) state.settings.fontSize = el.settingFontSize.value;
      if (el.settingBuffer) state.settings.buffer = el.settingBuffer.value;
      if (el.settingPlaybackEngine) state.settings.playbackEngine = window.PlaybackEnginePolicy
        ? window.PlaybackEnginePolicy.normalizeEnginePreference(el.settingPlaybackEngine.value)
        : (['auto', 'libvlc', 'browser'].includes(el.settingPlaybackEngine.value) ? el.settingPlaybackEngine.value : 'auto');
      if (el.settingAutoRefresh) state.settings.autoRefreshHours = Number(el.settingAutoRefresh.value);
      if (el.settingCompact) state.settings.compact = !!el.settingCompact.checked;
      if (el.settingAutoNextMirror) state.settings.autoFailover = !!el.settingAutoNextMirror.checked;
      if (el.settingResume) state.settings.resume = !!el.settingResume.checked;
      if (el.settingLowData) state.settings.lowData = !!el.settingLowData.checked;
      if (el.settingShowHidden) state.settings.showHidden = !!el.settingShowHidden.checked;
      const sv = id => { const n=document.getElementById(id); return n ? n.value : undefined; };
      const sc = id => { const n=document.getElementById(id); return n ? !!n.checked : undefined; };
      if (sc('settingNotifyPlaylistChanges') !== undefined) state.settings.notifyPlaylistChanges = sc('settingNotifyPlaylistChanges');
      if (sv('settingViewMode') !== undefined) state.settings.viewMode = sv('settingViewMode');
      if (sc('settingShowChNo') !== undefined) state.settings.showChannelNumbers = sc('settingShowChNo');
      if (sc('settingOnlyEpg') !== undefined) state.settings.onlyWithEpg = sc('settingOnlyEpg');
      if (sc('settingHideGeo') !== undefined) state.settings.hideGeoBlocked = sc('settingHideGeo');
      if (sv('settingEpgOffset') !== undefined) state.settings.epgOffsetMinutes = Number(sv('settingEpgOffset')||0);
      if (sv('settingMaxQuality') !== undefined) state.settings.maxQuality = sv('settingMaxQuality');
      if (sc('settingWeakNetwork') !== undefined) state.settings.weakNetworkMode = sc('settingWeakNetwork');
      if (sc('settingBatterySaver') !== undefined) state.settings.batterySaver = sc('settingBatterySaver');
      if (sc('settingAdaptiveQuality') !== undefined) state.settings.adaptiveQuality = sc('settingAdaptiveQuality');
      if (sc('settingAntiLag') !== undefined) state.settings.antiLagMode = sc('settingAntiLag');
      if (sc('settingDscpWmm') !== undefined) state.settings.dscpWmm = sc('settingDscpWmm');
      if (sc('settingWifiPerfLock') !== undefined) state.settings.wifiPerfLock = sc('settingWifiPerfLock');
      if (sc('settingPauseBg') !== undefined) state.settings.pauseBgDuringPlayback = sc('settingPauseBg');
      if (sc('settingSmartMirrorQos') !== undefined) state.settings.smartMirrorQos = sc('settingSmartMirrorQos');
      if (sc('settingPreferIpv4') !== undefined) state.settings.preferIpv4 = sc('settingPreferIpv4');
      if (sv('settingTimeshift') !== undefined) state.settings.timeshiftMode = sv('settingTimeshift');
      if (sv('settingPrefAudio') !== undefined) state.settings.preferredAudioLang = String(sv('settingPrefAudio')||'').trim();
      if (sv('settingPrefSub') !== undefined) state.settings.preferredSubtitleLang = String(sv('settingPrefSub')||'off').trim();
      if (sv('settingReminderLeadSeconds') !== undefined) state.settings.reminderLeadSeconds = window.ReminderCalendarPolicy.normalizeReminderLeadSeconds(sv('settingReminderLeadSeconds'));
      if (sv('settingSubtitleSize') !== undefined) state.settings.subtitleSize = window.SubtitleTrackPolicy.normalizeSubtitleSize(sv('settingSubtitleSize'));
      if (sv('settingSubtitleDelay') !== undefined) state.settings.subtitleDelayMs = window.SubtitleTrackPolicy.normalizeSubtitleDelay(sv('settingSubtitleDelay'));
      const nextKidsMode = sc('settingKidsMode');
      const nextParentalEnabled = sc('settingParentalEnabled');
      if (isParentalControlLocked()) {
        if ((nextKidsMode !== undefined && nextKidsMode !== !!state.settings.kidsMode) || nextParentalEnabled === false) showParentalPinRequired();
      } else {
        if (nextKidsMode !== undefined) state.settings.kidsMode = nextKidsMode;
        if (nextParentalEnabled !== undefined) state.settings.parentalEnabled = nextParentalEnabled;
      }
      normalizeSettings();
      applySettingsToUI();
      applyPreferredSubtitleTrack();
      persist();
      applyLanguage();
      renderPacks();
      applyFilter(); renderGroups(); renderChannelList();
      // refresh EPG views after offset/settings change
      const cur = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
      if (cur) updateChannelInfoPanel(cur);
      try { renderEpgGuide(); } catch(_) {}
      applyNetworkPreferencesToDesktop();
      applyAntiLagRuntime();
      // The controls save on change, so compare with what the running stream was started with.
      const playingKey = state.playing.channelKey;
      if (wasPlaybackActive && playingKey && state.playing.profile !== playbackProfile(playingKey)) {
        playChannelByKey(playingKey, { forceRestart: true, forceSourceIndex: state.playing.sourceIndex });
      }
      if (state.nav === 'settings') renderSettings();
      logEvent('info', 'Settings applied');
      showToast(state.lang === 'fa' ? 'تنظیمات اعمال شد' : 'Settings applied', 'good');
    });

    // Drag & drop M3U
    document.addEventListener('dragover', (e) => { e.preventDefault(); });
    document.addEventListener('drop', async (e) => {
      e.preventDefault();
      const f = e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files[0];
      if (!f) return;
      const name = f.name || 'playlist.m3u';
      if (!/\.(m3u8?|txt)$/i.test(name)) return;
      const content = await f.text();
      if (!content.trim()) return;
      if (!(await parseM3uAsync(content)).length) { showToast(t('invalidPlaylistFile'), 'error'); return; }
      const id = 'local_' + hashKey(name + '|' + Date.now());
      addLocalSource({ id, name, url: '', content, _local: true });
      renderPacks(); await selectPack(id);
    });

    if (window.desktopAPI && window.desktopAPI.onTrayCommand) {
      window.desktopAPI.onTrayCommand(handleTrayCommand);
    }
  }

  async function probePlaylistLinks() {
    const button = document.getElementById('btnProbePlaylistLinks');
    const output = document.getElementById('playlistAuditResult');
    if (!Array.isArray(state.channels) || !state.channels.length) {
      showToast(state.lang === 'fa' ? 'ابتدا پلی‌لیست را بارگذاری کنید.' : 'Load a playlist first.', 'error');
      return;
    }
    const byUrl = new Map();
    for (const channel of state.channels) for (const source of channel.sources || []) {
      const url = String(source && source.url || '').trim();
      if (/^https?:\/\//i.test(url) && !byUrl.has(url)) byUrl.set(url, { channelKey: channel.key, channelName: channelDisplayName(channel) || channel.name || '' });
    }
    const candidates = [...byUrl.entries()].slice(0, 50);
    const omitted = Math.max(0, byUrl.size - candidates.length);
    if (!candidates.length) {
      showToast(state.lang === 'fa' ? 'لینک HTTP/HTTPS برای آزمون پیدا نشد.' : 'No HTTP/HTTPS links to test.', 'error');
      return;
    }
    if (button) button.disabled = true;
    const results = [];
    let cursor = 0;
    const worker = async () => {
      while (cursor < candidates.length) {
        const index = cursor++;
        const [url, channelInfo] = candidates[index];
        const channelName = channelInfo.channelName;
        const controller = new AbortController();
        let timedOut = false;
        const timer = setTimeout(() => { timedOut = true; controller.abort(); }, 2200);
        let status = 'inconclusive', http = '';
        const classifyResponse = response => {
          if (response.type === 'opaque') return 'responded';
          http = `HTTP ${response.status}`;
          if (response.status === 404 || response.status === 410) return 'broken';
          if (response.status >= 500) return 'server-error';
          if (response.status >= 400) return 'access-restricted';
          return 'responded';
        };
        try {
          // Explicit user action only; request response headers, then cancel any stream body immediately.
          let response;
          try {
            response = await fetch(url, { method: 'GET', mode: 'cors', cache: 'no-store',
              headers: { Range: 'bytes=0-0' }, signal: controller.signal, redirect: 'follow' });
          } catch (corsOrNetworkError) {
            if (timedOut || controller.signal.aborted) throw corsOrNetworkError;
            // Some endpoints omit CORS headers. A no-cors retry can establish reachability,
            // but the opaque status is intentionally never labelled dead/alive by HTTP code.
            response = await fetch(url, { method: 'GET', mode: 'no-cors', cache: 'no-store',
              headers: { Range: 'bytes=0-0' }, signal: controller.signal, redirect: 'follow' });
          }
          status = classifyResponse(response);
          try { controller.abort(); } catch (_) {}
          try { if (response.body) await response.body.cancel(); } catch (_) {}
        } catch (_) { status = timedOut ? 'timeout' : 'inconclusive'; }
        finally { clearTimeout(timer); }
        results.push({ channelKey: channelInfo.channelKey, channelName, url, status, http });
        if (output) output.textContent = (state.lang === 'fa' ? `در حال آزمون ${results.length}/${candidates.length} لینک…` : `Testing ${results.length}/${candidates.length} links…`);
      }
    };
    try {
      await Promise.all(Array.from({ length: Math.min(5, candidates.length) }, worker));
      state.lastLinkProbeDeadUrls = results.filter(item => item.status === 'broken').map(item => item.url);
      const count = status => results.filter(item => item.status === status).length;
      const fa = state.lang === 'fa';
      const lines = fa ? [
        `تعداد بررسی‌شده: ${results.length}`, `پاسخ‌گو (وضعیت HTTP پنهان): ${count('responded')}`,
        `۴۰۴/۴۱۰: ${count('broken')}`, `محدود/نیازمند دسترسی: ${count('access-restricted')}`, `خطای سرور: ${count('server-error')}`,
        `نامشخص/مهلت‌گذشته: ${count('inconclusive') + count('timeout')}`,
        ...(omitted ? [`به‌دلیل محدودیت ایمنی بررسی‌نشده: ${omitted}`] : []),
        'آزمون فقط با درخواست دستی شما انجام شد؛ پاسخ‌ندادن به‌تنهایی خرابی قطعی نیست (ممکن است محدودیت شبکه باشد).'
      ] : [
        `Tested: ${results.length}`, `Responded (HTTP status hidden): ${count('responded')}`,
        `404/410: ${count('broken')}`, `Access-restricted: ${count('access-restricted')}`, `Server errors: ${count('server-error')}`,
        `Inconclusive/timed out: ${count('inconclusive') + count('timeout')}`,
        ...(omitted ? [`Not tested due to safety limit: ${omitted}`] : []),
        'Runs only after your click. A non-response is not conclusive; network restrictions may be responsible.'
      ];
      const failures = results.filter(item => item.status === 'broken').slice(0, 5);
      if (failures.length) lines.push((fa ? 'نمونهٔ خراب: ' : 'Broken examples: ') + failures.map(item => `${item.channelName} ${item.http}`).join(', '));
      if (output) output.textContent = lines.join(' · ');
      logEvent('info', `Link probe complete: ${results.length} tested, ${count('broken')} definitive broken responses; URLs stay local`);
      showToast(fa ? 'آزمون لینک‌ها تمام شد؛ نتیجه در عیب‌یابی است.' : 'Link test finished; see Diagnostics for results.', 'good');
    } finally { if (button) button.disabled = false; }
  }

  function channelRepairIdentity(channel, displayName) {
    const base = normalizeSearchText(displayName || channel.name || '').replace(/\b(4k|uhd|fhd|hd|sd|1080p|720p|live)\b/g, ' ').replace(/\s+/g, ' ').trim();
    const group = normalizeSearchText(channel.group || '');
    const tvgId = normalizeSearchText(channel.tvgId || channel.originalTvgId || '');
    return base ? `name:${group}:${base}` : (tvgId ? `id:${tvgId}` : '');
  }

  function inferChannelGroup(channel) {
    if (channel.group) return channel.group;
    const name = normalizeText([channel.name, channel.tvgName].filter(Boolean).join(' '));
    if (/(sport|football|soccer|basketball|ورزش|فوتبال|بسکتبال)/.test(name)) return state.lang === 'fa' ? 'ورزشی' : 'Sports';
    if (/(news|خبر|اخبار)/.test(name)) return state.lang === 'fa' ? 'اخبار' : 'News';
    if (/(movie|cinema|film|سینما|فیلم)/.test(name)) return state.lang === 'fa' ? 'فیلم' : 'Movies';
    if (/(kids|children|cartoon|کودک|کارتون)/.test(name)) return state.lang === 'fa' ? 'کودک' : 'Kids';
    if (/(music|radio|موسیقی|رادیو)/.test(name)) return state.lang === 'fa' ? 'موسیقی' : 'Music';
    return state.lang === 'fa' ? 'سایر' : 'Other';
  }

  function playlistAuditSummary(channels = state.channels || []) {
    const seen = new Map();
    const duplicateExamples = [];
    const equivalents = [];
    const hiddenDuplicates = [];
    const hiddenSeen = new Map();
    const equivalentKeys = new Set();
    const buckets = new Map();
    let duplicateCount = 0, missingName = 0, missingLink = 0, missingMetadata = 0, malformed = 0;
    for (let index = 0; index < channels.length; index++) {
      const ch = channels[index];
      const display = channelDisplayName(ch) || ch.name || '';
      const identifiers = [];
      const tvg = stableId(ch.originalTvgId || ch.tvgId || '');
      if (tvg) identifiers.push('id:' + tvg);
      for (const source of ch.sources || []) {
        const url = String(source && source.url || '').trim();
        if (/^https?:\/\//i.test(url)) identifiers.push('src:' + url.toLowerCase());
      }
      for (const identity of identifiers) {
        const prior = hiddenSeen.get(identity);
        const isHidden = !!(state.hiddenChannels && state.hiddenChannels[ch.key]);
        if (prior && (isHidden || prior.hidden) && hiddenDuplicates.length < 12) {
          hiddenDuplicates.push(`${prior.name} ↔ ${display} (${identity.startsWith('id:') ? 'ID' : 'source'})`);
        } else if (!prior) hiddenSeen.set(identity, { name: display, hidden: isHidden });
      }
      const name = normalizeSearchText(display);
      if (!name) missingName++;
      else if (seen.has(name)) {
        duplicateCount++;
        if (duplicateExamples.length < 5) duplicateExamples.push(`${display} (#${seen.get(name)+1}, #${index+1})`);
      } else seen.set(name, index);
      if (!ch.tvgId && !ch.tvgName && !ch.group && !ch.logoUrl) missingMetadata++;
      const sources = Array.isArray(ch.sources) ? ch.sources : [];
      if (!sources.length) missingLink++;
      for (const source of sources) {
        try { const u = new URL(source.url); if (!['http:','https:','udp:','rtmp:','rtsp:'].includes(u.protocol)) malformed++; }
        catch (_) { malformed++; }
      }
      const baseName = normalizeSearchText(display).replace(/\b(4k|uhd|fhd|hd|sd|1080p|720p|live)\b/g, ' ').replace(/\s+/g, ' ').trim();
      const tvgId = normalizeSearchText(ch.tvgId || ch.originalTvgId || '');
      const group = normalizeSearchText(ch.group || '');
      const bucketKey = tvgId ? `id:${tvgId}` : (baseName && group ? `name:${group}:${baseName}` : '');
      if (bucketKey && buckets.has(bucketKey)) {
        const other = buckets.get(bucketKey);
        const pairKey = [other.name, display].sort().join('|');
        if (other.name !== display && !equivalentKeys.has(pairKey) && equivalents.length < 8) {
          equivalentKeys.add(pairKey);
          equivalents.push(`${other.name} ↔ ${display}`);
        }
      } else if (bucketKey) buckets.set(bucketKey, { name: display, index });
    }
    return { channels, duplicateCount, duplicateExamples, hiddenDuplicates, equivalents, missingName, missingLink, missingMetadata, malformed };
  }

  function auditCurrentPlaylist(options = {}) {
    const target = document.getElementById('playlistAuditResult');
    const report = playlistAuditSummary();
    const fa = state.lang === 'fa';
    const lines = fa ? [
      `کانال‌ها: ${report.channels.length}`, `نام تکراری: ${report.duplicateCount}`, `نام ناقص: ${report.missingName}`,
      `بدون لینک: ${report.missingLink}`, `اطلاعات ناقص (شناسه/نام EPG، گروه و لوگو همگی خالی): ${report.missingMetadata}`, `نشانی نامعتبر/طرح پشتیبانی‌نشده: ${report.malformed}`,
      'بررسی ساختاری است و به لینک‌های پخش درخواست نمی‌فرستد.'
    ] : [
      `Channels: ${report.channels.length}`, `Duplicate names: ${report.duplicateCount}`, `Missing names: ${report.missingName}`,
      `No source URL: ${report.missingLink}`, `Sparse metadata (no EPG ID/name, group, or logo): ${report.missingMetadata}`, `Malformed/unsupported URLs: ${report.malformed}`,
      'Structural checks only; no stream URLs are requested.'
    ];
    if (report.duplicateExamples.length) lines.push((fa ? 'نمونهٔ تکراری: ' : 'Duplicate examples: ') + report.duplicateExamples.join(', '));
    if (report.hiddenDuplicates.length) lines.push((fa ? 'تکراری پنهان بر پایهٔ شناسه/منبع (فقط شناسایی؛ بدون ادغام): ' : 'Hidden duplicates by ID/source (identified only; never merged): ') + report.hiddenDuplicates.join(', '));
    if (report.equivalents.length) lines.push((fa ? 'شبکه‌های احتمالاً هم‌ارز (پیشنهاد؛ ادغام خودکار نمی‌شود): ' : 'Possible equivalent channels (suggestions only): ') + report.equivalents.join(', '));
    if (target) target.textContent = lines.join(' · ');
    logEvent('info', `Playlist audit: ${report.channels.length} channels, ${report.duplicateCount} duplicate names, ${report.missingLink} missing URLs, ${report.missingMetadata} sparse metadata rows, ${report.malformed} malformed URLs`);
    if (!options.quiet) showToast(fa ? 'بررسی پلی‌لیست انجام شد؛ جزئیات در عیب‌یابی.' : 'Playlist audit complete; details are in Diagnostics.', 'good');
    return report;
  }

  function suggestEpgMappings() {
    const box = document.getElementById('epgMappingSuggestions');
    const fa = state.lang === 'fa';
    if (!state.epg || !state.epg.loaded || !Object.keys(state.epg.map || {}).length) {
      if (box) box.textContent = fa ? 'ابتدا EPG را بارگذاری کنید؛ هیچ آزمون شبکه‌ای برای این پیشنهاد اجرا نمی‌شود.' : 'Load EPG first. This suggestion does not run any network tests.';
      return;
    }
    const keys = Object.keys(state.epg.map);
    const missing = (state.channels || []).filter(channel => !channel.tvgId && !channel.originalTvgId && !state.epgMappings[channel.key]);
    const suggestions = [];
    for (const channel of missing.slice(0, 100)) {
      const name = epgNorm(channel.tvgName || channel.name || '');
      if (!name) continue;
      let best = null, bestScore = 0;
      for (const key of keys) {
        const normalized = epgNorm(key);
        if (!normalized || normalized.length < 3) continue;
        const score = normalized === name ? 1 : (normalized.includes(name) || name.includes(normalized) ? 0.82 : 0);
        if (score > bestScore) { best = key; bestScore = score; }
      }
      if (best && bestScore >= 0.8) suggestions.push({ channel, key: best });
    }
    if (!box) return;
    if (!suggestions.length) {
      box.textContent = fa ? 'نگاشت پیشنهادی مطمئنی پیدا نشد؛ نگاشت خودکاری انجام نشد.' : 'No confident EPG mapping found. Nothing was mapped automatically.';
      return;
    }
    box.innerHTML = `<strong>${fa ? 'پیشنهادها — هر مورد نیازمند تأیید جداگانه است:' : 'Suggestions — approve each item individually:'}</strong>` + suggestions.slice(0,20).map(({channel,key}) =>
      `<div class="setting-row"><span>${escapeHtml(channelDisplayName(channel) || channel.name)} → ${escapeHtml(key)}</span><button type="button" class="btn-secondary" data-epg-confirm="${escapeHtml(channel.key)}" data-epg-key="${escapeHtml(key)}">${fa?'تأیید':'Approve'}</button></div>`).join('');
    box.querySelectorAll('[data-epg-confirm]').forEach(button => button.addEventListener('click', () => {
      const channelKey = button.getAttribute('data-epg-confirm');
      const epgKey = button.getAttribute('data-epg-key');
      if (!channelKey || !epgKey || !state.epg.map[epgNorm(epgKey)]) return;
      state.epgMappings[channelKey] = epgKey;
      persist();
      button.disabled = true;
      button.textContent = fa ? 'تأیید شد' : 'Approved';
      renderConfirmedEpgMappings();
      updateChannelInfoPanel(getChannelByKey(channelKey));
      renderEpgGuide();
    }));
  }

  function renderConfirmedEpgMappings() {
    const box = document.getElementById('epgConfirmedMappings');
    if (!box) return;
    const entries = Object.entries(state.epgMappings || {});
    const fa = state.lang === 'fa';
    if (!entries.length) {
      box.innerHTML = `<div class="muted-note">${fa ? 'هنوز نگاشتی تأیید نشده است.' : 'No approved mappings yet.'}</div>`;
      return;
    }
    box.innerHTML = entries.slice(0, 200).map(([channelKey, epgKey]) => {
      const channel = getChannelByKey(channelKey);
      const label = channel ? channelDisplayName(channel) || channel.name : channelKey;
      return `<div class="setting-row epg-mapping-row"><span>${escapeHtml(label)} → ${escapeHtml(epgKey)}</span><button class="btn-secondary btn-small" type="button" data-epg-remove="${escapeHtml(channelKey)}">${fa ? 'حذف نگاشت' : 'Remove mapping'}</button></div>`;
    }).join('');
    box.querySelectorAll('[data-epg-remove]').forEach(button => button.addEventListener('click', () => {
      const key = button.getAttribute('data-epg-remove');
      if (!key || !Object.prototype.hasOwnProperty.call(state.epgMappings, key)) return;
      delete state.epgMappings[key];
      persist();
      renderConfirmedEpgMappings();
      const channel = getChannelByKey(key);
      if (channel) updateChannelInfoPanel(channel);
      renderEpgGuide();
    }));
  }

  function renderMirrorStabilityReport() {
    const box = document.getElementById('playlistAuditResult');
    const fa = state.lang === 'fa';
    const periodSelect = document.getElementById('mirrorTrendPeriod');
    const period = periodSelect ? periodSelect.value : '30';
    const days = Number(period);
    const cutoff = Number.isFinite(days) && days > 0 ? Date.now() - days * 24 * 60 * 60 * 1000 : 0;
    const attempts = (state.playbackAttempts || []).filter(item => ['playing','failed'].includes(item.status) &&
      (!cutoff || Number(item.endedAt || item.startedAt || 0) >= cutoff));
    const rows = [];
    for (const channel of (state.channels || []).slice(0, 500)) {
      (channel.sources || []).forEach((source, index) => {
        const samples = attempts.filter(item => item.channelKey === channel.key && item.sourceIndex === index).slice(-8);
        if (!samples.length) return;
        const successes = samples.filter(item => item.status === 'playing');
        const avgStart = successes.length ? Math.round(successes.reduce((sum,item) => sum + (Number(item.durationMs)||0),0) / successes.length) : null;
        const bandwidth = samples.map(item => Number(item.bandwidthBps)).filter(value => Number.isFinite(value) && value > 0);
        let trend = fa ? 'نمونهٔ روند کم' : 'few trend samples';
        if (samples.length >= 4) {
          const split = Math.floor(samples.length / 2);
          const older = samples.slice(0, split), recent = samples.slice(split);
          const rate = list => list.filter(item => item.status === 'playing').length / list.length;
          const successDelta = rate(recent) - rate(older);
          const meanStart = list => {
            const values = list.filter(item => item.status === 'playing').map(item => Number(item.durationMs) || 0);
            return values.length ? values.reduce((a,b)=>a+b,0)/values.length : null;
          };
          const oldStart = meanStart(older), newStart = meanStart(recent);
          trend = successDelta > 0.2 || (oldStart != null && newStart != null && newStart < oldStart * 0.8)
            ? (fa ? 'روبه‌بهبود' : 'improving')
            : successDelta < -0.2 || (oldStart != null && newStart != null && newStart > oldStart * 1.25)
              ? (fa ? 'روبه‌افت' : 'declining') : (fa ? 'تقریباً باثبات' : 'roughly stable');
        }
        const health = state.channelHealth && state.channelHealth[channel.key];
        const latency = health && Date.now() - Number(health.checkedAt || 0) < 24*3600000 && Array.isArray(health.mirrors)
          ? health.mirrors.find(item => item.sourceIndex === index && item.status === 'ok') : null;
        rows.push({ name: channelDisplayName(channel) || channel.name, index, success: successes.length, total: samples.length, avgStart,
          bandwidth: bandwidth.length ? Math.round(bandwidth.reduce((a,b)=>a+b,0)/bandwidth.length) : null,
          latency: latency ? Number(latency.latencyMs) : null, buffer: samples[samples.length-1].bufferMode || 'unknown', trend });
      });
    }
    rows.sort((a,b) => (b.total - a.total) || (a.avgStart || 999999) - (b.avgStart || 999999));
    const lines = rows.slice(0,12).map(row => `${row.name} #${row.index+1}: ${row.trend}, ${row.success}/${row.total} ${fa?'پخش موفق':'successful starts'}, ${row.avgStart == null ? '—' : row.avgStart+' ms '+(fa?'شروع':'startup')}, ${row.latency == null ? (fa?'تأخیر نامشخص':'latency unknown') : row.latency+' ms '+(fa?'تأخیر دستی':'manual latency')}, ${row.bandwidth == null ? (fa?'پهنای‌باند HLS در دسترس نیست':'HLS bandwidth estimate unavailable') : (row.bandwidth/1000000).toFixed(1)+' Mbps'}, ${fa?'بافر':'buffer'}=${row.buffer}`).join(' · ');
    if (box) box.textContent = (lines || (fa ? 'هنوز نمونهٔ پخش محلی ثبت نشده است.' : 'No local playback samples yet.')) + (fa
      ? ' روند تقریبی است: پهنای‌باند فقط اگر HLS گزارش کند؛ تأخیر فقط از آزمون سلامت دستی؛ زمان شروع جانشین تقریبی بافر است. CORS/فایروال می‌توانند نتیجه را نامشخص کنند؛ هیچ آزمون تازه‌ای اجرا نشد.'
      : ' Estimates only: bandwidth appears only when HLS exposes it; latency comes only from manual health checks; startup time is a rough buffering proxy. CORS/firewalls can make results inconclusive. No new test was run.');
  }

  function maybeShowPlaylistHealthReport() {
    if (!state.settings.periodicHealthReport) return;
    const now = Date.now();
    if (now - Number(state.lastHealthReportAt || 0) < 24 * 60 * 60 * 1000) return;
    const report = auditCurrentPlaylist({ quiet: true });
    state.lastHealthReportAt = now;
    persist();
    const summary = state.lang === 'fa'
      ? `گزارش سلامت: ${report.channels.length} کانال، ${report.duplicateCount} نام تکراری، ${report.missingLink} بدون منبع. آزمون لینک شبکه‌ای همچنان دستی است.`
      : `Playlist health: ${report.channels.length} channels, ${report.duplicateCount} duplicate names, ${report.missingLink} missing sources. Network link tests remain manual.`;
    showToast(summary, 'good');
  }

  function m3uAttribute(value) {
    return String(value || '').replace(/["\r\n]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 300);
  }

  function createCleanPlaylistCopy() {
    const channels = state.channels || [];
    if (!channels.length) { showToast(state.lang === 'fa' ? 'پلی‌لیستی بارگذاری نشده است.' : 'No playlist is loaded.', 'error'); return; }
    const dead = new Set(state.lastLinkProbeDeadUrls || []);
    const merged = new Map();
    let duplicateRows = 0, repairedMetadata = 0, removedDead = 0, invalidRows = 0;
    for (const channel of channels) {
      const name = channelDisplayName(channel) || channel.name || '';
      const identity = channelRepairIdentity(channel, name);
      if (!identity) { invalidRows++; continue; }
      const sources = (channel.sources || []).filter(source => {
        const url = String(source && source.url || '').trim();
        let parsedUrl = null;
        try { parsedUrl = new URL(url); } catch (_) {}
        if (!isAllowedStreamUrl(url) || !parsedUrl || !parsedUrl.hostname || /[\s\r\n]/.test(url)) { invalidRows++; return false; }
        if (dead.has(url)) { removedDead++; return false; }
        return true;
      });
      if (!sources.length) continue;
      const existing = merged.get(identity);
      if (existing) {
        duplicateRows++;
        const known = new Set(existing.sources.map(source => source.url));
        existing.sources.push(...sources.filter(source => !known.has(source.url)));
      } else {
        const repairedName = name || `Channel ${merged.size + 1}`;
        const group = inferChannelGroup(channel);
        if (!channel.tvgName || !channel.group) repairedMetadata++;
        merged.set(identity, { name: repairedName, tvgId: channel.tvgId || channel.originalTvgId || '',
          tvgName: channel.tvgName || repairedName, group, logoUrl: safeHttpUrl(channel.logoUrl), sources: sources.slice() });
      }
    }
    if (!merged.size) { showToast(state.lang === 'fa' ? 'کانال قابل‌ترمیمی پیدا نشد.' : 'No channels can be repaired.', 'error'); return; }
    const fa = state.lang === 'fa';
    const confirmed = window.confirm(fa
      ? `نسخهٔ تازه ساخته شود؟\nتکراری‌های ادغام‌شده: ${duplicateRows}\nفرادادهٔ تکمیل‌شده: ${repairedMetadata}\nلینک‌های خرابِ تأییدشده و حذف‌شده: ${removedDead}\nردیف‌های نامعتبر: ${invalidRows}\nگروه‌های حدسی را بازبینی کنید؛ پلی‌لیست اصلی تغییر نمی‌کند.`
      : `Create a separate cleaned copy?\nDuplicate rows merged: ${duplicateRows}\nMetadata fields filled: ${repairedMetadata}\nConfirmed dead links removed: ${removedDead}\nInvalid rows skipped: ${invalidRows}\nThe source playlist will not be modified.`);
    if (!confirmed) return;
    const lines = ['#EXTM3U'];
    for (const channel of merged.values()) for (const source of channel.sources) {
      const attrs = [`tvg-id="${m3uAttribute(channel.tvgId)}"`, `tvg-name="${m3uAttribute(channel.tvgName)}"`,
        `group-title="${m3uAttribute(channel.group)}"`];
      if (channel.logoUrl) attrs.push(`tvg-logo="${m3uAttribute(channel.logoUrl)}"`);
      lines.push(`#EXTINF:-1 ${attrs.join(' ')},${m3uAttribute(channel.name)}`, ...window.FavoritesExportPolicy.headerLines(source), String(source.url).trim());
    }
    downloadBlob(lines.join('\n') + '\n', '4kings-tv-cleaned-playlist.m3u');
    logEvent('good', `Created cleaned playlist copy: ${merged.size} channel identities; source was not modified`);
    showToast(fa ? 'نسخهٔ ترمیم‌شده دانلود شد؛ پلی‌لیست اصلی دست‌نخورده ماند.' : 'Clean copy downloaded; original playlist was left untouched.', 'good');
  }

  function bindEvents() {
    bindExtraFeatures();
    bindAppDialog();
    let channelListResizeFrame = 0;
    window.addEventListener('resize', () => {
      if (channelListResizeFrame) return;
      channelListResizeFrame = window.requestAnimationFrame(() => {
        channelListResizeFrame = 0;
        if (typeof el.channelList._onScrollMore === 'function') el.channelList._onScrollMore();
      });
    }, { passive: true });
    if (el.btnToggleSmartHome) el.btnToggleSmartHome.addEventListener('click', () => {
      if (state.settings.smartRecommendations === false) return;
      state.smartHomeExpanded = !state.smartHomeExpanded;
      renderSmartHome();
    });
    const auditButton = document.getElementById('btnPlaylistAudit');
    if (auditButton) auditButton.addEventListener('click', auditCurrentPlaylist);
    const playlistChangeFilter = document.getElementById('playlistChangeFilter');
    if (playlistChangeFilter) playlistChangeFilter.addEventListener('change', renderPlaylistChanges);
    const playlistChangeButton = document.getElementById('btnShowPlaylistChanges');
    if (playlistChangeButton) playlistChangeButton.addEventListener('click', renderPlaylistChanges);
    const mirrorTrendButton = document.getElementById('btnMirrorTrendReport');
    if (mirrorTrendButton) mirrorTrendButton.addEventListener('click', renderMirrorStabilityReport);
    const mirrorTrendPeriod = document.getElementById('mirrorTrendPeriod');
    if (mirrorTrendPeriod) mirrorTrendPeriod.addEventListener('change', renderMirrorStabilityReport);
    const epgSuggestionButton = document.getElementById('btnSuggestEpgMappings');
    if (epgSuggestionButton) epgSuggestionButton.addEventListener('click', suggestEpgMappings);
    const cleanPlaylistButton = document.getElementById('btnCreateCleanPlaylist');
    if (cleanPlaylistButton) cleanPlaylistButton.addEventListener('click', createCleanPlaylistCopy);
    const linkProbeButton = document.getElementById('btnProbePlaylistLinks');
    if (linkProbeButton) linkProbeButton.addEventListener('click', probePlaylistLinks);
    const periodicHealthReport = document.getElementById('settingPeriodicHealthReport');
    if (periodicHealthReport) periodicHealthReport.addEventListener('change', () => {
      state.settings.periodicHealthReport = periodicHealthReport.checked;
      persist();
      showToast(state.lang === 'fa' ? 'گزارش سلامت روزانه ذخیره شد' : 'Daily health report preference saved', 'good');
    });
    const recommendationFeedback = document.getElementById('settingRecommendationFeedback');
    if (recommendationFeedback) recommendationFeedback.addEventListener('change', () => {
      state.settings.recommendationFeedbackEnabled = recommendationFeedback.checked;
      if (!recommendationFeedback.checked) state.recommendationFeedback = {};
      persist();
      renderChannelList();
      showToast(state.lang === 'fa' ? 'تنظیم ذخیرهٔ بازخورد به‌روز شد' : 'Feedback storage preference saved', 'good');
    });
    const smartRecommendations = document.getElementById('settingSmartRecommendations');
    if (smartRecommendations) smartRecommendations.addEventListener('change', () => {
      state.settings.smartRecommendations = smartRecommendations.checked;
      if (!smartRecommendations.checked) state.smartHomeExpanded = false;
      persist();
      applyFilter(); renderGroups(); renderChannelList();
      showToast(state.lang === 'fa' ? 'تنظیم پیشنهادهای محلی ذخیره شد' : 'Local recommendation setting saved', 'good');
    });

    // Nav
    el.navHome.addEventListener('click', () => {
      state.nav = 'home';
      hideSettingsShowMain();
      renderNav();
      renderPacks();
      loadAndShowActivePack(false);
    });
    el.navFavorites.addEventListener('click', showFavorites);
    el.navRecent.addEventListener('click', showRecent);

    // Topbar
    el.btnReload.addEventListener('click', () => {
      if (state.nav === 'favorites') { showFavorites(); return; }
      if (state.nav === 'recent') { showRecent(); return; }
      loadAndShowActivePack(true);
    });
    el.btnLang.addEventListener('click', toggleLanguage);

    // Search
    const onSearch = debounce(() => {
      state.search = el.searchInput.value || '';
      applyFilter();
      renderGroups();
      renderChannelList();
    }, 120);
    el.searchInput.addEventListener('input', onSearch);
    el.searchInput.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') {
        el.searchInput.value = '';
        state.search = '';
        applyFilter();
        renderGroups();
        renderChannelList();
        el.searchInput.blur();
      }
    });

    // Player controls
    el.btnPlayPause.addEventListener('click', togglePlayPause);
    el.btnStop.addEventListener('click', stopPlayback);
    el.btnPrev.addEventListener('click', () => playRelative(-1));
    el.btnNext.addEventListener('click', () => playRelative(1));
    el.btnRetry.addEventListener('click', retryOrNextMirror);
    el.btnFavorite.addEventListener('click', () => {
      const key = state.playing.channelKey || state.selectedChannelKey;
      if (key) toggleFavoriteByKey(key);
    });
    el.btnMute.addEventListener('click', toggleMute);
    el.volumeRange.addEventListener('input', () => {
      const percent = Math.max(0, Math.min(100, Number(el.volumeRange.value)));
      const v = percent / 100;
      if (state.playing.activeEngine === 'libvlc') {
        if (window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'set-volume', value: percent, attemptId: activeLibVlcAttemptId }).catch(() => {});
        if (v > 0 && libVlcMuted) {
          libVlcMuted = false;
          if (window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'set-mute', value: false, attemptId: activeLibVlcAttemptId }).catch(() => {});
        }
      } else {
        el.video.volume = v;
        if (v > 0 && el.video.muted) el.video.muted = false;
      }
      rememberCurrentVolumePreference(percent);
      syncMuteButton();
      persist();
    });
    if (el.btnResetChannelVolume) el.btnResetChannelVolume.addEventListener('click', () => {
      const channelKey = state.playing.channelKey || state.selectedChannelKey;
      if (!channelKey) return;
      state.settings.volumeByChannel = window.ChannelVolumePolicy.clearVolumeForChannel(
        state.settings.volumeByChannel,
        channelKey,
      );
      applyVolumeForCurrentChannel();
      persist();
    });
    if (el.settingDefaultVolume) {
      el.settingDefaultVolume.addEventListener('input', () => {
        if (el.settingDefaultVolumeValue) el.settingDefaultVolumeValue.value = `${window.ChannelVolumePolicy.normalizeVolume(el.settingDefaultVolume.value)}%`;
      });
    }
    el.btnPiP.addEventListener('click', togglePiP);
    el.btnFullscreen.addEventListener('click', toggleFullscreen);
    el.btnCopyLink.addEventListener('click', copyCurrentLink);
    el.btnStreamHeaders.addEventListener('click', openStreamHeadersModal);
    el.btnOpenExternal.addEventListener('click', openCurrentExternal);

    // File / URL
    el.btnOpenFile.addEventListener('click', openLocalFile);
    el.btnAddUrl.addEventListener('click', openUrlModal);
    el.urlModalBackdrop.addEventListener('click', closeUrlModal);
    el.urlModalCancel.addEventListener('click', closeUrlModal);
    el.urlModalOk.addEventListener('click', submitUrlModal);

    // Xtream accounts and the on-demand panel
    if (el.btnAddXtream) el.btnAddXtream.addEventListener('click', openXtreamModal);
    if (el.xtreamModalBackdrop) el.xtreamModalBackdrop.addEventListener('click', closeXtreamModal);
    if (el.xtreamModalCancel) el.xtreamModalCancel.addEventListener('click', closeXtreamModal);
    if (el.xtreamModalOk) el.xtreamModalOk.addEventListener('click', submitXtreamModal);
    if (el.xtreamModalPass) el.xtreamModalPass.addEventListener('keydown', (e) => { if (e.key === 'Enter') submitXtreamModal(); });
    if (el.btnXtreamVod) el.btnXtreamVod.addEventListener('click', openXtreamVodModal);
    if (el.vodModalBackdrop) el.vodModalBackdrop.addEventListener('click', closeXtreamVodModal);
    if (el.vodCloseModal) el.vodCloseModal.addEventListener('click', closeXtreamVodModal);
    if (el.vodTabMovies) el.vodTabMovies.addEventListener('click', () => { vodUi.tab = 'movies'; vodUi.categoryId = '__all__'; vodUi.page = 1; vodUi.seriesId = null; renderXtreamVodPanel(); });
    if (el.vodTabSeries) el.vodTabSeries.addEventListener('click', () => { vodUi.tab = 'series'; vodUi.categoryId = '__all__'; vodUi.page = 1; vodUi.seriesId = null; renderXtreamVodPanel(); });
    if (el.vodAccountSelect) el.vodAccountSelect.addEventListener('change', () => { vodUi.accountId = el.vodAccountSelect.value; vodUi.page = 1; vodUi.seriesId = null; renderXtreamVodPanel(); });
    if (el.vodSearch) el.vodSearch.addEventListener('input', debounce(() => { vodUi.search = el.vodSearch.value; vodUi.page = 1; renderXtreamVodPanel(); }, 250));

    // Global search, catch-up and recording
    if (el.btnGlobalSearch) el.btnGlobalSearch.addEventListener('click', () => openGlobalSearchModal(el.searchInput ? el.searchInput.value : ''));
    if (el.globalSearchBackdrop) el.globalSearchBackdrop.addEventListener('click', closeGlobalSearchModal);
    if (el.globalSearchClose) el.globalSearchClose.addEventListener('click', closeGlobalSearchModal);
    if (el.globalSearchInput) el.globalSearchInput.addEventListener('input', debounce(() => { globalSearchUi.query = el.globalSearchInput.value; renderGlobalSearch(); }, 200));
    if (el.btnRecord) el.btnRecord.addEventListener('click', toggleRecordingForCurrentChannel);
    if (el.btnRecordingToggle) el.btnRecordingToggle.addEventListener('click', toggleRecordingForCurrentChannel);
    if (el.btnOpenRecordingsFolder && window.desktopAPI && window.desktopAPI.openRecordingsFolder) {
      el.btnOpenRecordingsFolder.addEventListener('click', () => window.desktopAPI.openRecordingsFolder().catch(() => {}));
    }
    el.urlModalUrl.addEventListener('keydown', (e) => { if (e.key === 'Enter') submitUrlModal(); });
    el.urlModalName.addEventListener('keydown', (e) => { if (e.key === 'Enter') el.urlModalUrl.focus(); });
    el.streamHeadersBackdrop.addEventListener('click', closeStreamHeadersModal);
    el.streamHeadersCancel.addEventListener('click', closeStreamHeadersModal);
    el.streamHeadersSave.addEventListener('click', saveStreamHeaders);
    el.streamHeadersReset.addEventListener('click', resetStreamHeaders);

    // External links
    el.btnOpenRepo.addEventListener('click', () => openExternal(REPO_WEB));
    el.btnOpenReleases.addEventListener('click', () => openExternal(RELEASES_URL));

    // Video events
    el.video.addEventListener('play', () => { if (state.playing.activeEngine !== 'libvlc') el.btnPlayPause.textContent = '⏸'; notifyPlaybackActive(isPlaybackActive()); });
    el.video.addEventListener('playing', () => {
      if (state.playing.activeEngine === 'libvlc') return;
      recordPlaybackResumed();
      setPlayStatsFreshness('current');
      if (state.playing.activeEngine === 'hls.js' && hlsInstance) updatePlayStatsFromHls(hlsInstance);
      else updatePlayStatsFromNativeVideo();
      clearStartupWatchdog();
      finishPlaybackAttempt('playing');
      applyVodResumeIfPending();
      notifyPlaybackActive(true);
    });
    el.video.addEventListener('pause', () => {
      if (state.playing.activeEngine !== 'libvlc') el.btnPlayPause.textContent = '▶';
      if (['hls.js', 'html5-native'].includes(state.playing.activeEngine)) {
        recordPlaybackPaused();
        recordVodProgress('pause').catch(() => {});
        setPlayStatsFreshness('paused');
      }
      notifyPlaybackActive(isPlaybackActive());
    });
    el.video.addEventListener('ended', () => {
      if (['hls.js', 'html5-native'].includes(state.playing.activeEngine)) {
        recordPlaybackPaused(true);
        recordVodProgress('ended').catch(() => {});
        setPlayStatsFreshness('ended');
      }
      notifyPlaybackActive(isPlaybackActive());
    });
    el.video.addEventListener('waiting', () => {
      // 'waiting' also fires while a stream starts and after a seek; warn only about a real, lasting stall.
      if (!recordPlaybackWaiting()) return;
      if (state.settings && state.settings.antiLagMode) logEvent('warn', 'Buffering... (anti-lag mode active)');
      const stalledRequest = playbackRequestId;
      setTimeout(() => {
        const now = Date.now();
        if (stalledRequest !== playbackRequestId || el.video.paused || el.video.readyState >= 3 || now - (adaptiveState.lastAdviceAt || 0) <= 90000) return;
        adaptiveState.lastAdviceAt = now;
        showToast(state.lang === 'fa' ? 'بافر متوقف شد؛ اتصال را بررسی کنید و در صورت تکرار، کیفیت پایین‌تر یا آینهٔ دیگری را امتحان کنید.' : 'Playback stalled; check the connection, then try lower quality or another mirror if it repeats.', 'warn');
      }, 3000);
    });
    el.video.addEventListener('volumechange', syncMuteButton);
    el.video.addEventListener('error', () => {
      // Native video error (non-hls or hls.js not active)
      if (state.playing.activeEngine === 'libvlc' || hlsInstance) return; // hls.js handles its own errors
      const ch = getChannelByKey(state.playing.channelKey);
      if (!ch) return;
      // Don't failover if we just cleared src
      if (!el.video.getAttribute('src') && !el.video.currentSrc) return;
      // Chromium cannot demux raw MPEG-TS and some other containers; libVLC can.
      if (tryLibVlcPlaybackFallback(ch, state.playing.sourceIndex, 'unsupported')) return;
      console.warn('Video element error, failing over');
      failoverToNextMirror(ch, 'video-error');
    });

    // Keyboard shortcuts
    document.addEventListener('keydown', (e) => {
      const tag = (e.target && e.target.tagName) ? e.target.tagName.toLowerCase() : '';
      const typing = ['input', 'textarea', 'select'].includes(tag) || (e.target && e.target.isContentEditable);
      // A clicked button keeps focus: leave it Space and Enter, but let other shortcuts through.
      const activatesControl = ['button', 'a', 'summary'].includes(tag) && (e.key === ' ' || e.key === 'Enter');

      if (e.key === 'Escape') {
        if (isAppDialogOpen()) { closeAppDialog(null); return; }
        if (el.keyboardShortcutsModal && el.keyboardShortcutsModal.classList.contains('show')) { setKeyboardShortcutsOpen(false); return; }
        if (el.streamHeadersModal && el.streamHeadersModal.classList.contains('show')) { closeStreamHeadersModal(); return; }
        if (el.urlModal && el.urlModal.classList.contains('show')) { closeUrlModal(); return; }
        if (state.playing.activeEngine === 'libvlc' && window.desktopAPI && window.desktopAPI.exitLibVlcFullscreen) {
          e.preventDefault();
          const attemptId = activeLibVlcAttemptId;
          window.desktopAPI.exitLibVlcFullscreen(attemptId).then((result) => {
            if (attemptId !== activeLibVlcAttemptId) return;
            if (!result || !result.handled) {
              if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
              else if (document.body.classList.contains('mini-player')) toggleMiniPlayer();
            }
          }).catch(() => {});
          return;
        }
        if (document.fullscreenElement) { document.exitFullscreen().catch(() => {}); return; }
        if (document.body.classList.contains('mini-player')) { toggleMiniPlayer(); return; }
        if (typing) { e.target.blur(); return; }
        return;
      }
      if (isAppDialogOpen()) return;
      if (el.keyboardShortcutsModal && el.keyboardShortcutsModal.classList.contains('show')) return;
      if (!typing && e.key === '?' && !e.ctrlKey && !e.metaKey && !e.altKey) {
        e.preventDefault();
        setKeyboardShortcutsOpen(true);
        return;
      }
      if ((e.ctrlKey || e.metaKey) && (e.key || '').toLowerCase() === 'k') {
        e.preventDefault();
        if (el.searchInput) { el.searchInput.focus(); el.searchInput.select(); }
        return;
      }
      if (e.ctrlKey || e.metaKey || e.altKey) return;
      if (typing || activatesControl) return;

      const k = (e.key || '').toLowerCase();
      const shortcutAction = window.KeyboardShortcutPolicy.actionForKey(state.settings.keyboardShortcuts, e.code);
      if (k === '/' && !typing) {
        e.preventDefault();
        if (el.searchInput) { el.searchInput.focus(); el.searchInput.select(); }
        return;
      }

      if (shortcutAction === 'playPause') {
        e.preventDefault();
        togglePlayPause();
      } else if (e.key === 'ArrowUp') {
        e.preventDefault();
        const v = Math.min(100, Number(el.volumeRange.value) + 5);
        el.volumeRange.value = String(v);
        if (state.playing.activeEngine === 'libvlc') {
          if (window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'set-volume', value: v, attemptId: activeLibVlcAttemptId }).catch(() => {});
          if (v > 0 && libVlcMuted) { libVlcMuted = false; window.desktopAPI.controlLibVlc({ action: 'set-mute', value: false, attemptId: activeLibVlcAttemptId }).catch(() => {}); }
        } else {
          el.video.volume = v / 100;
          if (el.video.muted && v > 0) el.video.muted = false;
        }
        rememberCurrentVolumePreference(v);
        syncMuteButton();
        persist();
      } else if (e.key === 'ArrowDown') {
        e.preventDefault();
        const v = Math.max(0, Number(el.volumeRange.value) - 5);
        el.volumeRange.value = String(v);
        if (state.playing.activeEngine === 'libvlc') {
          if (window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'set-volume', value: v, attemptId: activeLibVlcAttemptId }).catch(() => {});
        } else el.video.volume = v / 100;
        rememberCurrentVolumePreference(v);
        syncMuteButton();
        persist();
      } else if (e.key === 'ArrowLeft') {
        if (state.playing.activeEngine === 'libvlc' && window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'seek-by-ms', value: -10000, attemptId: activeLibVlcAttemptId }).catch(() => {});
        else try { el.video.currentTime = Math.max(0, (el.video.currentTime || 0) - 10); } catch(_){}
      } else if (e.key === 'ArrowRight') {
        if (state.playing.activeEngine === 'libvlc' && window.desktopAPI && window.desktopAPI.controlLibVlc) window.desktopAPI.controlLibVlc({ action: 'seek-by-ms', value: 10000, attemptId: activeLibVlcAttemptId }).catch(() => {});
        else try { el.video.currentTime = (el.video.currentTime || 0) + 10; } catch(_){}
      } else if (shortcutAction === 'mute') {
        toggleMute();
      } else if (shortcutAction === 'fullscreen') {
        toggleFullscreen();
      } else if (shortcutAction === 'next') {
        playRelative(1);
      } else if (shortcutAction === 'previous') {
        playRelative(-1);
      } else if (shortcutAction === 'retry') {
        retryOrNextMirror();
      } else if (shortcutAction === 'stop') {
        stopPlayback();
      } else if (shortcutAction === 'favorite') {
        toggleFavoriteSelected();
      } else if (shortcutAction === 'miniPlayer') {
        toggleMiniPlayer();
      } else if (shortcutAction === 'alwaysOnTop') {
        toggleAlwaysOnTop();
      } else if (shortcutAction === 'openVlc') {
        openCurrentInVlc();
      } else if (e.key === 'Enter') {
        const active = state.filteredChannels.find(ch => ch.key === state.selectedChannelKey);
        if (active) playChannelByKey(active.key);
      }
    });
  }

  function syncMuteButton() {
    const muted = state.playing.activeEngine === 'libvlc' ? (libVlcMuted || Number(el.volumeRange.value) === 0) : (el.video.muted || el.video.volume === 0);
    el.btnMute.textContent = muted ? '🔇' : '🔊';
  }

  async function openExternal(url) {
    if (window.desktopAPI && window.desktopAPI.openExternal) {
      await window.desktopAPI.openExternal(url);
    } else {
      window.open(url, '_blank');
    }
  }

  function refreshActivePlaylistOnStartup() {
    const pack = getActivePack();
    const generation = state.packLoadGeneration;
    loadPack(pack, { force: true, generation })
      .then(() => { renderPlaylistSyncStatus(); logEvent('info', 'Startup playlist refresh completed: ' + pack.id); })
      .catch(err => {
        if (generation !== state.packLoadGeneration) return;
        const safeError = summarizePlaylistLoadError(err);
        state.playlistSync = { kind: 'error', packId: pack.id, attemptedAt: Date.now(), error: safeError,
        verifiedCount: 0, fileCount: 0, diagnostics: compactRepositoryDiagnostics(err.repositoryDiagnostics || []) };
        renderPlaylistSyncStatus();
        logEvent('warn', 'Startup playlist refresh failed: ' + pack.id + ' (' + safeError + ')');
      });
  }

  async function init() {
    loadPersisted();
    // Indian content remains available to the repository's other clients, but
    // is no longer part of the Windows desktop catalog; remove any old local copy.
    clearRetiredIndianPackCache();
    normalizeSettings();
    state.profileData[state.activeProfileId] = captureProfileSnapshot();
    connectEmbeddedEngineEvents();
    applySettingsToUI();
    bindEvents();

    // Restore volume
    const v = Math.max(0, Math.min(100, Number(el.volumeRange.value)));
    el.video.volume = v / 100;
    syncMuteButton();

    // Version
    try {
      if (window.desktopAPI && window.desktopAPI.getAppVersion) {
        const ver = await window.desktopAPI.getAppVersion();
        if (ver) {
          window._appVersion = ver;
          const av = $('appVersion');
          if (av) av.textContent = 'v' + ver;
        }
      }
    } catch (_) { /* ignore */ }
    if (!window._appVersion) window._appVersion = '';

    // Always-on-top initial state
    try {
      if (window.desktopAPI && window.desktopAPI.getAlwaysOnTop) {
        state.alwaysOnTop = !!(await window.desktopAPI.getAlwaysOnTop());
        if (el.btnAlwaysOnTop) el.btnAlwaysOnTop.classList.toggle('active', state.alwaysOnTop);
      }
    } catch (_) {}

    applyLanguage();
    applySettingsToUI();
    applyNetworkPreferencesToDesktop();
    renderNav();
    renderPacks();
    if (!state.onboardingComplete) initializeOnboarding();

    // Validate the persisted playlist before startup sync, regardless of the
    // view restored at launch.
    const exists = getAllPacks().some(p => p.id === state.activePackId);
    if (!exists) {
      state.activePackId = 'full';
      persist();
    }

    // Initial load. Always bypass the in-memory playlist cache at startup so
    // the selected repository playlist is fetched at its latest revision.
    if (state.onboardingComplete) {
      if (state.nav === 'favorites') {
        showFavorites(); refreshBuildMeta(); refreshActivePlaylistOnStartup();
      } else if (state.nav === 'recent') {
        showRecent(); refreshBuildMeta(); refreshActivePlaylistOnStartup();
      } else if (state.nav === 'settings') {
        showSettings(); refreshBuildMeta(); refreshActivePlaylistOnStartup();
      } else await loadAndShowActivePack(true);
    }

    // Periodic sync (like Android background refresh, but foreground-safe).
    // Refresh build metadata every 15 min.
    setInterval(() => { if (shouldPauseBackgroundWork()) { logEvent('info','Background refresh skipped (playback active)'); return; } refreshBuildMeta(); }, 15 * 60 * 1000);

    // EPG fetch (best effort)
    fetchEpg().catch(()=>{});
    setInterval(sampleResourceUsage, 5000);
    setInterval(tuneAdaptiveQuality, 5000);
    // fetchEpg itself skips a guide younger than six hours; checking often catches it when it ages or after playback.
    setInterval(() => { if (shouldPauseBackgroundWork()) return; fetchEpg().catch(()=>{}); }, 15 * 60 * 1000);

    // "Now" and "next" change while a channel stays open.
    setInterval(() => {
      const channel = getChannelByKey(state.playing.channelKey || state.selectedChannelKey);
      if (!document.hidden && channel && state.epg.loaded) renderEpgForChannel(channel);
    }, 60 * 1000);

    // Playback stats updater
    setInterval(() => {
      if (document.hidden || !isPlaybackActive()) return;
      if (state.playing.activeEngine === 'hls.js' && hlsInstance) updatePlayStatsFromHls(hlsInstance);
      else if (state.playing.activeEngine === 'html5-native' && el.video && !el.video.paused) updatePlayStatsFromNativeVideo();
      renderPlaybackSessionSummary();
    }, 5000);

    // Auto-refresh active playlist based on setting (checked every minute).
    const autoRefreshState = { last: Date.now() };
    setInterval(() => {
      const hrs = Number(state.settings.autoRefreshHours || 0);
      if (!hrs) return;
      const now = Date.now();
      if (now - autoRefreshState.last < hrs * 60 * 60 * 1000) return;
      if (shouldPauseBackgroundWork()) { logEvent('info', 'Auto-refresh deferred (playback active / anti-lag).'); return; }
      autoRefreshState.last = now;
      if (state.nav === 'home' && !state.loading && !state.refreshing) {
        loadAndShowActivePack(true).catch(() => {});
      } else {
        refreshBuildMeta();
      }
    }, 60 * 1000);
  }

  // Start
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }

})();
