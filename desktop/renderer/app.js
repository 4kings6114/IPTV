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
      id: 'indian', path: 'indian/playlist.m3u',
      alternativesPath: 'indian/playlist-alternatives.m3u', backupPath: 'indian/playlist-backup.m3u',
      category: PackCategory.REGIONAL,
      titleFa: 'پکیج فیلم و موزیک هند', titleEn: 'Indian Cinema & Music',
      subtitleFa: 'بالیوود و موزیک هند با EPG اختصاصی', subtitleEn: 'Dedicated Bollywood & Indian pack',
      badge: 'IN', p1: '#F59E0B', p2: '#16A34A',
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
      aboutText: '4Kings TV Desktop نسخهٔ دسکتاپ پلیر پروژهٔ 4Kings IPTV است. پلی‌لیست‌ها را از مخزن رسمی می‌خواند و می‌توانید فایل یا لینک M3U دلخواه خود را هم اضافه کنید. این برنامه فقط پلیر است و محتوای استریم را میزبانی نمی‌کند.',
      live: 'زنده',
      copyLink: 'کپی لینک',
      openInBrowser: 'باز کردن در مرورگر',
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
      aboutText: '4Kings TV Desktop is the desktop player companion for the 4Kings IPTV project. It reads playlists from the official repository, and you can also add your own M3U file or URL. This app is a player only and does not host any stream content.',
      live: 'LIVE',
      copyLink: 'Copy link',
      openInBrowser: 'Open in browser',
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
    },
  };

  // ---------------------------------------------------------------------------
  // State
  // ---------------------------------------------------------------------------
  const STORAGE_KEY = '4kings_desktop_v1';
  const state = {
    lang: 'fa',
    nav: 'home',           // home | favorites | recent
    activePackId: 'full',
    customSources: [],     // [{id, name, url, path?}]
    channels: [],          // current loaded channels
    filteredChannels: [],
    groups: [],
    activeGroup: '__all__',
    search: '',
    selectedChannelKey: null,
    playing: {
      channelKey: null,
      sourceIndex: 0,
      failedSources: new Set(),
    },
    favorites: {},         // key -> { key, name, logoUrl, group, url, packId, sources, savedAt }
    recent: [],            // [{key,name,logoUrl,group,packId,sources,watchedAt}]
    loading: false,
    loadingError: null,
    packCache: new Map(),  // packId -> {channels, ts}
    buildMeta: null,       // {generatedAt, channels, revision}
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
    btnOpenExternal: $('btnOpenExternal'),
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
    favCount: $('favCount'),
    sidebarStatus: $('sidebarStatus'),
    brandSub: $('brandSub'),
    toast: $('toast'),
    urlModal: $('urlModal'),
    urlModalBackdrop: $('urlModalBackdrop'),
    urlModalTitle: $('urlModalTitle'),
    urlModalSub: $('urlModalSub'),
    urlModalNameLabel: $('urlModalNameLabel'),
    urlModalUrlLabel: $('urlModalUrlLabel'),
    urlModalName: $('urlModalName'),
    urlModalUrl: $('urlModalUrl'),
    urlModalCancel: $('urlModalCancel'),
    urlModalOk: $('urlModalOk'),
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
      .replace(/[^\p{L}\p{N}]+/gu, ' ')
      .trim();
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

  function showToast(message, type = '') {
    el.toast.textContent = message;
    el.toast.className = 'toast show' + (type ? ' ' + type : '');
    clearTimeout(showToast._timer);
    showToast._timer = setTimeout(() => { el.toast.classList.remove('show'); }, 2400);
  }

  function setStatus(text) {
    el.sidebarStatus.textContent = text;
  }

  function persist() {
    try {
      const payload = {
        lang: state.lang,
        activePackId: state.activePackId,
        customSources: state.customSources,
        favorites: state.favorites,
        recent: state.recent.slice(0, 60),
        volume: Number(el.volumeRange.value),
      };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
    } catch (_) { /* ignore */ }
  }

  function loadPersisted() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return;
      const p = JSON.parse(raw);
      if (p && typeof p === 'object') {
        if (p.lang === 'fa' || p.lang === 'en') state.lang = p.lang;
        if (typeof p.activePackId === 'string') state.activePackId = p.activePackId;
        if (Array.isArray(p.customSources)) state.customSources = p.customSources.filter(Boolean).slice(0, 30);
        if (p.favorites && typeof p.favorites === 'object') state.favorites = p.favorites;
        if (Array.isArray(p.recent)) state.recent = p.recent.filter(Boolean).slice(0, 60);
        if (Number.isFinite(p.volume)) el.volumeRange.value = String(Math.max(0, Math.min(100, p.volume)));
      }
    } catch (_) { /* ignore */ }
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
  const ALLOWED_SCHEMES = ['http://', 'https://', 'rtsp://', 'rtmp://', 'udp://'];

  function isAllowedStreamUrl(url) {
    const u = String(url || '').trim().toLowerCase();
    return ALLOWED_SCHEMES.some(s => u.startsWith(s));
  }

  function stripBidi(s) {
    return String(s || '').replace(/[\u200E\u200F\u202A-\u202E\u2066-\u2069]/g, '').trim();
  }

  function sanitizeLogoUrl(url) {
    const u = String(url || '').trim();
    if (!u) return '';
    if (!/^https?:\/\//i.test(u)) return '';
    return u;
  }

  function parseAttributes(attrPart) {
    const attrs = {};
    const re = /([a-zA-Z0-9_-]+)="([^"]*)"/g;
    let m;
    while ((m = re.exec(attrPart)) !== null) {
      attrs[m[1].toLowerCase()] = m[2];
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
    // "User-Agent=foo&Referer=bar" or "User-Agent=foo|Referer=bar"
    const out = [];
    const parts = String(value || '').split(/[&|]/);
    for (const part of parts) {
      const eq = part.indexOf('=');
      if (eq <= 0) continue;
      const k = part.slice(0, eq).trim();
      const v = part.slice(eq + 1).trim();
      if (k && v) out.push([k, decodeURIComponentSafe(v)]);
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

  function parseM3u(text) {
    const lines = String(text || '').replace(/^\uFEFF/, '').split(/\r?\n/);
    const entries = [];
    let pendingExtinf = null;
    let ua = '';
    let referer = '';
    let origin = '';

    for (let i = 0; i < lines.length; i++) {
      const line = lines[i].trim();
      if (!line || line.toUpperCase().startsWith('#EXTM3U')) continue;

      if (line.toUpperCase().startsWith('#EXTINF:')) {
        pendingExtinf = line.slice(8);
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
          let inQuotes = false;
          for (let c = 0; c < ext.length; c++) {
            const ch = ext[c];
            if (ch === '"') inQuotes = !inQuotes;
            else if (ch === ',' && !inQuotes) { commaIdx = c; break; }
          }
          const attrPart = commaIdx >= 0 ? ext.slice(0, commaIdx) : ext;
          const rawTitle = commaIdx >= 0 ? ext.slice(commaIdx + 1).trim() : '';
          const attrs = parseAttributes(attrPart);
          const title = stripBidi(rawTitle || attrs['tvg-name'] || 'Channel');
          const tvgId = String(attrs['tvg-id'] || '').trim();
          const originalTvgId = String(attrs['x-original-tvg-id'] || '').trim();
          const group = stripBidi(attrs['group-title'] || '') || 'Other';
          const logoUrl = sanitizeLogoUrl(String(attrs['tvg-logo'] || '').trim());
          const number = attrs['tvg-chno'] ? parseInt(attrs['tvg-chno'], 10) : null;
          const quality = detectQuality(attrs['tvg-quality'] || '', title);
          const country = String(attrs['tvg-country'] || '').trim().toLowerCase();
          const language = String(attrs['tvg-language'] || '').trim().toLowerCase();

          entries.push({
            name: title,
            group,
            tvgId,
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
          });
        }
        pendingExtinf = null;
        ua = ''; referer = ''; origin = '';
      }
    }
    return entries;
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
    const byName = new Map(); // nameKey -> [keys]
    const byChno = new Map(); // number -> [keys]
    const seenKeys = new Set();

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
      const key = seenKeys.has(baseKey) ? `${baseKey}#${idx}` : baseKey;
      seenKeys.add(key);

      const primarySource = makeSource(entry, state.lang === 'fa' ? 'اصلی · Primary' : 'Primary', false);
      const channel = {
        key,
        packId,
        number: entry.number,
        name: entry.name,
        group: entry.group || 'Other',
        tvgId: entry.tvgId || '',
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

      const sid = stableId(entry.tvgId);
      const osid = stableId(entry.originalTvgId);
      if (sid) addIndex(byId, sid, key);
      if (osid && osid !== sid) addIndex(byId, osid, key);
      if (nk && nk.length >= 3) addIndex(byName, nk, key);
      if (Number.isFinite(entry.number)) addIndex(byChno, entry.number, key);
    });

    function resolveTargets(entry) {
      const sid = stableId(entry.tvgId);
      const osid = stableId(entry.originalTvgId);
      const idMatches = [...new Set([...(byId.get(sid) || []), ...(byId.get(osid) || [])])];
      if (idMatches.length > 0) {
        if (Number.isFinite(entry.number) && idMatches.length > 1) {
          const chnoKeys = new Set(byChno.get(entry.number) || []);
          const exact = idMatches.filter(k => chnoKeys.has(k));
          if (exact.length > 0) return exact;
        }
        return idMatches;
      }
      const nk = nameKey(entry.name);
      if (Number.isFinite(entry.number) && nk.length >= 3) {
        const chnoMatches = byChno.get(entry.number) || [];
        const nameMatches = new Set(byName.get(nk) || []);
        const both = chnoMatches.filter(k => nameMatches.has(k));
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

  async function fetchTextWithFallback(relativePath, timeoutMs = 20000) {
    const urls = candidateUrls(relativePath);
    let lastErr = null;
    for (const url of urls) {
      try {
        const text = await fetchText(url, timeoutMs);
        if (text && text.trim().length > 0) return { text, url };
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error('Failed to fetch: ' + relativePath);
  }

  async function fetchText(url, timeoutMs = 20000) {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), timeoutMs);
    try {
      const res = await fetch(url, {
        signal: ctrl.signal,
        cache: 'no-store',
        redirect: 'follow',
      });
      if (!res.ok) throw new Error(`HTTP ${res.status} for ${url}`);
      return await res.text();
    } finally {
      clearTimeout(timer);
    }
  }

  async function fetchBuildMeta() {
    // Read build_summary.json / publication.json like the Android app, for sync info.
    const candidates = [
      PAGES_BASE + 'build_summary.json',
      RAW_BASE + 'build_summary.json',
    ];
    for (const url of candidates) {
      try {
        const text = await fetchText(url, 12000);
        const j = JSON.parse(text);
        if (j && typeof j === 'object') {
          return {
            generatedAt: j.generated_at || j.generatedAt || '',
            channels: Number.isFinite(j.channels) ? j.channels : null,
            total: j.total || null,
            source: url,
          };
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

  async function loadPack(pack, options = {}) {
    const force = !!options.force;
    const cached = state.packCache.get(pack.id);
    const now = Date.now();
    if (!force && cached && (now - cached.ts) < 10 * 60 * 1000 && cached.channels.length > 0) {
      return cached.channels;
    }

    // Custom/local source
    if (pack._custom) {
      const channels = await loadCustomPack(pack);
      state.packCache.set(pack.id, { channels, ts: now });
      return channels;
    }

    const [primaryRes, altRes, backupRes] = await Promise.allSettled([
      fetchTextWithFallback(pack.path, 25000),
      pack.alternativesPath ? fetchTextWithFallback(pack.alternativesPath, 25000) : Promise.resolve({ text: '' }),
      pack.backupPath ? fetchTextWithFallback(pack.backupPath, 25000) : Promise.resolve({ text: '' }),
    ]);

    if (primaryRes.status !== 'fulfilled') {
      throw primaryRes.reason || new Error('Primary playlist fetch failed');
    }

    const primaryEntries = parseM3u(primaryRes.value.text);
    if (primaryEntries.length === 0) throw new Error('Empty playlist');

    const altEntries = altRes.status === 'fulfilled' && altRes.value.text ? parseM3u(altRes.value.text) : [];
    const backupEntries = backupRes.status === 'fulfilled' && backupRes.value.text ? parseM3u(backupRes.value.text) : [];

    const channels = buildChannelsWithMirrors(pack.id, primaryEntries, altEntries, backupEntries);
    state.packCache.set(pack.id, { channels, ts: now });
    return channels;
  }

  async function loadCustomPack(pack) {
    if (pack._localContent) {
      const entries = parseM3u(pack._localContent);
      return buildChannelsWithMirrors(pack.id, entries, [], []);
    }
    if (pack._url) {
      const text = await fetchText(pack._url, 25000);
      const entries = parseM3u(text);
      if (entries.length === 0) throw new Error('Empty playlist');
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
    return [...PACKS, ...custom];
  }

  function getActivePack() {
    return getAllPacks().find(p => p.id === state.activePackId) || PACKS[0];
  }

  function renderPacks() {
    const packs = getAllPacks();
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
    const favN = Object.keys(state.favorites).length;
    el.favCount.textContent = String(favN);
  }

  function renderGroups() {
    const groups = state.groups;
    const allLabel = t('all');
    let html = `<button class="pill${state.activeGroup === '__all__' ? ' active' : ''}" data-group="__all__">${escapeHtml(allLabel)}</button>`;
    for (const g of groups) {
      const active = state.activeGroup === g ? ' active' : '';
      html += `<button class="pill${active}" data-group="${escapeHtml(g)}" title="${escapeHtml(g)}">${escapeHtml(g)}</button>`;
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

  function renderChannelList() {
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

    // Render in chunks to keep UI responsive for large playlists
    const CHUNK = 200;
    const total = items.length;
    const renderCount = Math.min(total, CHUNK);
    el.channelList.innerHTML = buildChannelItemsHtml(items, 0, renderCount);

    bindChannelItemEvents(el.channelList);

    // If there are more, progressively render on scroll / idle
    if (total > CHUNK) {
      let rendered = renderCount;
      const onScroll = () => {
        if (rendered >= total) return;
        const nearBottom = el.channelList.scrollTop + el.channelList.clientHeight >= el.channelList.scrollHeight - 600;
        if (!nearBottom) return;
        const next = Math.min(total, rendered + CHUNK);
        const frag = document.createElement('div');
        frag.innerHTML = buildChannelItemsHtml(items, rendered, next);
        // Move children
        while (frag.firstChild) {
          const node = frag.firstChild;
          el.channelList.appendChild(node);
        }
        bindChannelItemEvents(el.channelList, rendered);
        rendered = next;
      };
      el.channelList._onScrollMore = onScroll;
      el.channelList.addEventListener('scroll', onScroll);
      // Also render more if the list is short / no scroll
      setTimeout(() => { onScroll(); }, 50);
    }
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
    const logo = ch.logoUrl ? `<img src="${escapeHtml(ch.logoUrl)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.style.display='none';this.nextElementSibling.style.display='flex';" /><span class="channel-logo-fallback" style="display:none;">${escapeHtml(channelInitial(ch.name))}</span>`
      : `<span class="channel-logo-fallback">${escapeHtml(channelInitial(ch.name))}</span>`;
    const q = ch.quality ? `<span class="channel-quality ${qualityClass(ch.quality)}">${escapeHtml(ch.quality)}</span>` : '';
    const num = Number.isFinite(ch.number) ? String(ch.number) : String(index + 1);
    const metaGroup = escapeHtml(ch.group || '');
    const favClass = isFav ? 'fav-on' : 'fav-off';
    const favIcon = isFav ? '★' : '☆';

    return `
      <div class="channel-item${active}${playing}" data-ch-key="${escapeHtml(ch.key)}" data-index="${index}">
        <div class="channel-num">${escapeHtml(num)}</div>
        <div class="channel-logo">${logo}</div>
        <div class="channel-body">
          <div class="channel-name" title="${escapeHtml(ch.name)}">${escapeHtml(ch.name)}</div>
          <div class="channel-meta">
            <span class="channel-group" title="${escapeHtml(ch.group || '')}">${metaGroup}</span>
            ${q}
          </div>
        </div>
        <div class="channel-actions">
          <button class="icon-btn ${favClass}" data-fav-key="${escapeHtml(ch.key)}" title="Favorite">${favIcon}</button>
        </div>
      </div>`;
  }

  function bindChannelItemEvents(container, fromIndex = 0) {
    // Bind only items that don't have handlers
    container.querySelectorAll('.channel-item').forEach(item => {
      if (item._bound) return;
      item._bound = true;
      item.addEventListener('click', (e) => {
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
      item.addEventListener('dblclick', (e) => {
        const favBtn = e.target.closest('[data-fav-key]');
        if (favBtn) return;
        const key = item.getAttribute('data-ch-key');
        if (key) playChannelByKey(key, { forceRestart: true });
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

  function applyFilter() {
    const q = normalizeText(state.search);
    const group = state.activeGroup;
    let list = state.channels;

    if (group && group !== '__all__') {
      list = list.filter(ch => (ch.group || 'Other') === group);
    }

    if (q) {
      list = list.filter(ch => {
        const hay = normalizeText((ch.name || '') + ' ' + (ch.group || '') + ' ' + (ch.tvgId || ''));
        return hay.includes(q);
      });
    }

    state.filteredChannels = list;
  }

  function getChannelByKey(key) {
    if (!key) return null;
    // Search in current channels first
    const found = state.channels.find(c => c.key === key);
    if (found) return found;
    // Search in favorites (stored snapshot)
    const fav = state.favorites[key];
    if (fav && fav.sources && fav.sources.length) {
      return {
        key: fav.key,
        packId: fav.packId || '',
        name: fav.name || 'Channel',
        group: fav.group || '',
        logoUrl: fav.logoUrl || '',
        quality: fav.quality || '',
        sources: fav.sources,
        number: null,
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
        logoUrl: rec.logoUrl || '',
        quality: rec.quality || '',
        sources: rec.sources,
        number: null,
      };
    }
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

  function destroyHls() {
    if (hlsInstance) {
      try { hlsInstance.destroy(); } catch (_) { /* noop */ }
      hlsInstance = null;
    }
  }

  function isHlsUrl(url) {
    const u = String(url || '').toLowerCase();
    return u.includes('.m3u8') || u.includes('.m3u') || u.includes('format=m3u8') || u.includes('output=m3u8');
  }

  function getSourceLabel(source, index, total) {
    const base = source.label || `${t('source')} ${index + 1}`;
    return `${base} (${index + 1}/${total})`;
  }

  async function applyStreamHeadersForChannel(channel, source) {
    if (!window.desktopAPI || !window.desktopAPI.setStreamHeaders) return;
    const rules = [];
    // Apply same headers for all source hosts in this channel (helps on redirects/mirrors)
    for (const s of (channel.sources || [])) {
      try {
        const host = new URL(s.url).hostname.toLowerCase();
        if (!host) continue;
        if (s.userAgent || s.referer || s.origin) {
          rules.push({ host, ua: s.userAgent || '', referer: s.referer || '', origin: s.origin || '' });
        }
      } catch (_) { /* ignore */ }
    }
    // Ensure current source host is included
    try {
      const host = new URL(source.url).hostname.toLowerCase();
      if (host && !rules.some(r => r.host === host)) {
        rules.push({ host, ua: source.userAgent || '', referer: source.referer || '', origin: source.origin || '' });
      }
    } catch (_) { /* ignore */ }

    try {
      await window.desktopAPI.setStreamHeaders({
        rules,
        defaultUa: source.userAgent || '',
        defaultReferer: source.referer || '',
        defaultOrigin: source.origin || '',
      });
    } catch (_) { /* ignore */ }
  }

  function updateNowPlayingUI(channel, source, sourceIndex) {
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

    el.nowName.textContent = channel.name || 'Channel';
    const group = channel.group || '';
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

  async function playChannelByKey(key, opts = {}) {
    const channel = getChannelByKey(key);
    if (!channel) return;

    state.selectedChannelKey = key;
    markChannelSelected(key);

    // reset failover state when switching channel (unless retry requested)
    state.playing.channelKey = key;
    state.playing.failedSources = new Set();
    state.playing.sourceIndex = 0;

    // Add to recent
    pushRecent(channel);
    persist();

    // Update URL bar state / header
    updateNowPlayingUI(channel, channel.sources[0], 0);

    await playCurrentSource(channel, { forceRestart: !!opts.forceRestart });
  }

  async function playCurrentSource(channel, opts = {}) {
    if (!channel) return;
    const sources = channel.sources || [];
    if (sources.length === 0) {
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
      showToast(t('allMirrorsFailed'), 'error');
      setStatus(t('error'));
      return;
    }
    state.playing.sourceIndex = idx;
    const source = sources[idx];

    updateNowPlayingUI(channel, source, idx);
    setStatus(t('playing') + ': ' + channel.name);

    await applyStreamHeadersForChannel(channel, source);

    destroyHls();
    el.video.pause();
    el.video.removeAttribute('src');
    el.video.load();

    const url = source.url;
    const useHls = isHlsUrl(url);

    // Prefer hls.js for m3u8
    if (useHls && window.Hls && window.Hls.isSupported()) {
      const hls = new window.Hls({
        enableWorker: true,
        lowLatencyMode: false,
        backBufferLength: 90,
        maxBufferLength: 30,
        maxMaxBufferLength: 60,
        liveSyncDurationCount: 3,
        manifestLoadingTimeOut: 15000,
        manifestLoadingMaxRetry: 2,
        levelLoadingTimeOut: 15000,
        fragLoadingTimeOut: 20000,
        fragLoadingMaxRetry: 2,
        xhrSetup: function(xhr /*, url */) {
          // Headers are handled by Electron main process webRequest interceptor.
          // But we can also set withCredentials false.
          xhr.withCredentials = false;
        },
      });
      hlsInstance = hls;

      let mediaErrorRecoveryAttempts = 0;

      hls.on(window.Hls.Events.MEDIA_ATTACHED, () => {
        hls.loadSource(url);
      });

      hls.on(window.Hls.Events.MANIFEST_PARSED, () => {
        const p = el.video.play();
        if (p && typeof p.catch === 'function') {
          p.catch(() => { /* autoplay blocked or other */ });
        }
      });

      hls.on(window.Hls.Events.ERROR, (_event, data) => {
        if (!data) return;
        if (data.fatal) {
          switch (data.type) {
            case window.Hls.ErrorTypes.NETWORK_ERROR:
              console.warn('[HLS] fatal network error', data);
              hls.destroy();
              if (hlsInstance === hls) hlsInstance = null;
              failoverToNextMirror(channel, 'network');
              break;
            case window.Hls.ErrorTypes.MEDIA_ERROR:
              mediaErrorRecoveryAttempts++;
              if (mediaErrorRecoveryAttempts <= 2) {
                console.warn('[HLS] media error, trying recover', data);
                try { hls.recoverMediaError(); } catch (_) {
                  hls.destroy();
                  if (hlsInstance === hls) hlsInstance = null;
                  failoverToNextMirror(channel, 'media');
                }
              } else {
                hls.destroy();
                if (hlsInstance === hls) hlsInstance = null;
                failoverToNextMirror(channel, 'media');
              }
              break;
            default:
              console.warn('[HLS] fatal error', data);
              hls.destroy();
              if (hlsInstance === hls) hlsInstance = null;
              failoverToNextMirror(channel, 'other');
              break;
          }
        }
      });

      hls.attachMedia(el.video);
      return;
    }

    // Native / direct playback (mp4, etc., or Safari-like native HLS if any)
    el.video.src = url;
    el.video.load();
    try {
      await el.video.play();
    } catch (e) {
      // Some browsers return promise rejection for autoplay; user can click play.
      // But if it's a real error, the 'error' event will also fire.
      console.warn('play() rejected:', e);
    }
  }

  function failoverToNextMirror(channel, reason) {
    if (!channel || !channel.sources || channel.sources.length === 0) return;
    const current = state.playing.sourceIndex;
    state.playing.failedSources.add(current);

    const total = channel.sources.length;
    const failedCount = state.playing.failedSources.size;
    if (failedCount >= total) {
      showToast(t('allMirrorsFailed'), 'error');
      setStatus(t('error') + ': ' + t('allMirrorsFailed'));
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

  function stopPlayback() {
    destroyHls();
    try { el.video.pause(); } catch (_) {}
    el.video.removeAttribute('src');
    el.video.load();
    setStatus(t('stopped'));
    el.btnPlayPause.textContent = '▶';
    // keep selected channel but mark not playing
    // don't clear playing.channelKey so UI still shows what was selected
  }

  function togglePlayPause() {
    if (!state.playing.channelKey) {
      // play selected or first
      const key = state.selectedChannelKey || (state.filteredChannels[0] && state.filteredChannels[0].key);
      if (key) playChannelByKey(key);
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
    // Try next mirror
    failoverToNextMirror(ch, 'manual');
  }

  // ---------------------------------------------------------------------------
  // Favorites / Recent
  // ---------------------------------------------------------------------------
  function toggleFavoriteByKey(key) {
    const ch = getChannelByKey(key);
    if (!ch) return;
    if (state.favorites[key]) {
      delete state.favorites[key];
      showToast(t('favRemoved'));
    } else {
      state.favorites[key] = {
        key: ch.key,
        name: ch.name,
        logoUrl: ch.logoUrl || '',
        group: ch.group || '',
        quality: ch.quality || '',
        packId: ch.packId || state.activePackId,
        sources: (ch.sources || []).slice(0, 8),
        savedAt: Date.now(),
      };
      showToast(t('favAdded'), 'good');
    }
    persist();
    renderNav();
    // update visible favorite buttons
    if (state.nav === 'favorites') {
      refreshCurrentView();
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
  }

  function pushRecent(channel) {
    if (!channel || !channel.key) return;
    const entry = {
      key: channel.key,
      name: channel.name,
      logoUrl: channel.logoUrl || '',
      group: channel.group || '',
      quality: channel.quality || '',
      packId: channel.packId || state.activePackId,
      sources: (channel.sources || []).slice(0, 8),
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
    renderNav();
    renderPacks();
    await loadAndShowActivePack();
    persist();
  }

  async function loadAndShowActivePack(force = false) {
    const pack = getActivePack();
    el.pageTitle.textContent = packTitle(pack);
    el.pageSubtitle.textContent = packSubtitle(pack);
    state.loading = true;
    state.loadingError = null;
    state.channels = [];
    state.filteredChannels = [];
    state.groups = [];
    renderGroups();
    renderChannelList();

    // Refresh build metadata (sync with project playlist updates) in background.
    refreshBuildMeta();

    try {
      setStatus(t('loadingPlaylist'));
      const channels = await loadPack(pack, { force });
      state.channels = channels;
      state.groups = computeGroups(channels);
      state.activeGroup = '__all__';
      applyFilter();
      state.loading = false;
      state.loadingError = null;
      renderGroups();
      renderChannelList();
      setStatus(t('ready'));
      updateSyncStatusLine();
    } catch (err) {
      console.error('Load pack failed', err);
      state.loading = false;
      state.loadingError = (err && err.message) ? err.message : String(err);
      state.channels = [];
      state.filteredChannels = [];
      state.groups = [];
      renderGroups();
      renderChannelList();
      setStatus(t('error'));
    }
  }

  function showFavorites() {
    state.nav = 'favorites';
    state.activeGroup = '__all__';
    state.search = '';
    el.searchInput.value = '';
    renderNav();
    renderPacks();
    el.pageTitle.textContent = t('favorites');
    el.pageSubtitle.textContent = t('officialRepo');

    const items = Object.values(state.favorites)
      .sort((a, b) => (b.savedAt || 0) - (a.savedAt || 0))
      .map(f => ({
        key: f.key,
        packId: f.packId || '',
        number: null,
        name: f.name,
        group: f.group || t('favorites'),
        tvgId: '',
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
    state.nav = 'recent';
    state.activeGroup = '__all__';
    state.search = '';
    el.searchInput.value = '';
    renderNav();
    renderPacks();
    el.pageTitle.textContent = t('recent');
    el.pageSubtitle.textContent = t('officialRepo');

    const items = state.recent.map(r => ({
      key: r.key,
      packId: r.packId || '',
      number: null,
      name: r.name,
      group: r.group || t('recent'),
      tvgId: '',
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
    el.overlayTitle.textContent = t('selectChannel');
    el.overlaySub.textContent = t('selectChannelSub');

    // Update dynamic bits
    renderPacks();
    renderNav();
    renderGroups();
    // Refresh count label with proper locale
    el.channelCount.textContent = `${state.filteredChannels.length.toLocaleString(isFa ? 'fa-IR' : 'en-US')} ${t('channelWord')}`;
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
    }
    // Reload active pack labels inside list? source labels change language; re-render list is cheap enough
    // but don't refetch. Just rerender.
    renderChannelList();
  }

  function toggleLanguage() {
    state.lang = state.lang === 'fa' ? 'en' : 'fa';
    persist();
    applyLanguage();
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
  function submitUrlModal() {
    const name = el.urlModalName.value.trim();
    const url = el.urlModalUrl.value.trim();
    if (!url || !/^https?:\/\//i.test(url)) {
      showToast(t('invalidUrl'), 'error');
      return;
    }
    const id = 'custom_' + hashKey(url + '|' + Date.now());
    const src = {
      id,
      name: name || (new URL(url).hostname),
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

  // ---------------------------------------------------------------------------
  // File open
  // ---------------------------------------------------------------------------
  async function openLocalFile() {
    // Electron path
    if (window.desktopAPI && window.desktopAPI.openM3uFile) {
      try {
        const res = await window.desktopAPI.openM3uFile();
        if (!res || res.canceled) return;
        const name = res.name || 'Local M3U';
        const content = res.content || '';
        if (!content.trim()) {
          showToast('Empty file', 'error');
          return;
        }
        const id = 'local_' + hashKey((res.filePath || name) + '|' + Date.now());
        const src = { id, name, url: '', content, _local: true };
        state.customSources.push(src);
        persist();
        renderPacks();
        showToast(t('fileLoaded'), 'good');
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
      input.accept = '.m3u,.m3u8,.txt,text/plain';
      input.onchange = async () => {
        const file = input.files && input.files[0];
        if (!file) return;
        const content = await file.text();
        if (!content.trim()) { showToast('Empty file', 'error'); return; }
        const name = file.name || 'Local M3U';
        const id = 'local_' + hashKey(name + '|' + Date.now());
        const src = { id, name, url: '', content, _local: true };
        state.customSources.push(src);
        persist();
        renderPacks();
        showToast(t('fileLoaded'), 'good');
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
    const src = ch.sources[state.playing.sourceIndex] || ch.sources[0];
    if (window.desktopAPI && window.desktopAPI.openExternal) {
      await window.desktopAPI.openExternal(src.url);
    } else {
      window.open(src.url, '_blank');
    }
  }

  async function toggleFullscreen() {
    // Try video fullscreen first (better UX for playback)
    const wrap = document.getElementById('playerVideoWrap');
    if (!document.fullscreenElement) {
      try {
        if (wrap.requestFullscreen) await wrap.requestFullscreen();
        else if (el.video.requestFullscreen) await el.video.requestFullscreen();
      } catch (_) {
        if (window.desktopAPI && window.desktopAPI.toggleFullscreen) window.desktopAPI.toggleFullscreen();
      }
    } else {
      try { await document.exitFullscreen(); } catch (_) { /* noop */ }
    }
  }

  async function togglePiP() {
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
  // Events / init
  // ---------------------------------------------------------------------------
  function bindEvents() {
    // Nav
    el.navHome.addEventListener('click', () => {
      state.nav = 'home';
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
    el.btnMute.addEventListener('click', () => {
      el.video.muted = !el.video.muted;
      syncMuteButton();
    });
    el.volumeRange.addEventListener('input', () => {
      const v = Math.max(0, Math.min(100, Number(el.volumeRange.value))) / 100;
      el.video.volume = v;
      if (v > 0 && el.video.muted) el.video.muted = false;
      syncMuteButton();
      persist();
    });
    el.btnPiP.addEventListener('click', togglePiP);
    el.btnFullscreen.addEventListener('click', toggleFullscreen);
    el.btnCopyLink.addEventListener('click', copyCurrentLink);
    el.btnOpenExternal.addEventListener('click', openCurrentExternal);

    // File / URL
    el.btnOpenFile.addEventListener('click', openLocalFile);
    el.btnAddUrl.addEventListener('click', openUrlModal);
    el.urlModalBackdrop.addEventListener('click', closeUrlModal);
    el.urlModalCancel.addEventListener('click', closeUrlModal);
    el.urlModalOk.addEventListener('click', submitUrlModal);
    el.urlModalUrl.addEventListener('keydown', (e) => { if (e.key === 'Enter') submitUrlModal(); });
    el.urlModalName.addEventListener('keydown', (e) => { if (e.key === 'Enter') el.urlModalUrl.focus(); });

    // External links
    el.btnOpenRepo.addEventListener('click', () => openExternal(REPO_WEB));
    el.btnOpenReleases.addEventListener('click', () => openExternal(RELEASES_URL));

    // Video events
    el.video.addEventListener('play', () => { el.btnPlayPause.textContent = '⏸'; });
    el.video.addEventListener('pause', () => { el.btnPlayPause.textContent = '▶'; });
    el.video.addEventListener('volumechange', syncMuteButton);
    el.video.addEventListener('error', () => {
      // Native video error (non-hls or hls.js not active)
      if (hlsInstance) return; // hls.js handles its own errors
      const ch = getChannelByKey(state.playing.channelKey);
      if (!ch) return;
      // Don't failover if we just cleared src
      if (!el.video.getAttribute('src') && !el.video.currentSrc) return;
      console.warn('Video element error, failing over');
      failoverToNextMirror(ch, 'video-error');
    });

    // Keyboard shortcuts
    document.addEventListener('keydown', (e) => {
      if (e.ctrlKey || e.metaKey || e.altKey) return;
      const tag = (e.target && e.target.tagName) ? e.target.tagName.toLowerCase() : '';
      const typing = tag === 'input' || tag === 'textarea' || tag === 'select' || e.target.isContentEditable;

      if (e.key === '/' && !typing) {
        e.preventDefault();
        el.searchInput.focus();
        el.searchInput.select();
        return;
      }
      if (e.key === 'Escape') {
        if (el.urlModal.classList.contains('show')) { closeUrlModal(); return; }
        if (document.fullscreenElement) { document.exitFullscreen().catch(() => {}); return; }
        if (typing) { e.target.blur(); return; }
        return;
      }
      if (typing) return;

      if (e.key === ' ' || e.code === 'Space') {
        e.preventDefault();
        togglePlayPause();
      } else if (e.key === 'ArrowUp') {
        e.preventDefault();
        const v = Math.min(100, Number(el.volumeRange.value) + 5);
        el.volumeRange.value = String(v);
        el.video.volume = v / 100;
        if (el.video.muted && v > 0) el.video.muted = false;
        syncMuteButton();
        persist();
      } else if (e.key === 'ArrowDown') {
        e.preventDefault();
        const v = Math.max(0, Number(el.volumeRange.value) - 5);
        el.volumeRange.value = String(v);
        el.video.volume = v / 100;
        syncMuteButton();
        persist();
      } else if (e.key === 'm' || e.key === 'M') {
        el.video.muted = !el.video.muted;
        syncMuteButton();
      } else if (e.key === 'f' || e.key === 'F') {
        toggleFullscreen();
      } else if (e.key === 'n' || e.key === 'N') {
        playRelative(1);
      } else if (e.key === 'p' || e.key === 'P') {
        playRelative(-1);
      } else if (e.key === 'r' || e.key === 'R') {
        retryOrNextMirror();
      }
    });
  }

  function syncMuteButton() {
    const muted = el.video.muted || el.video.volume === 0;
    el.btnMute.textContent = muted ? '🔇' : '🔊';
  }

  async function openExternal(url) {
    if (window.desktopAPI && window.desktopAPI.openExternal) {
      await window.desktopAPI.openExternal(url);
    } else {
      window.open(url, '_blank');
    }
  }

  async function init() {
    loadPersisted();
    bindEvents();

    // Restore volume
    const v = Math.max(0, Math.min(100, Number(el.volumeRange.value)));
    el.video.volume = v / 100;
    syncMuteButton();

    // Version
    try {
      if (window.desktopAPI && window.desktopAPI.getAppVersion) {
        const ver = await window.desktopAPI.getAppVersion();
        if (ver) $('appVersion').textContent = 'v' + ver;
      }
    } catch (_) { /* ignore */ }

    applyLanguage();
    renderNav();
    renderPacks();

    // Initial load
    if (state.nav === 'favorites') {
      showFavorites();
    } else if (state.nav === 'recent') {
      showRecent();
    } else {
      // Make sure activePackId is valid
      const exists = getAllPacks().some(p => p.id === state.activePackId);
      if (!exists) state.activePackId = 'full';
      await loadAndShowActivePack(false);
    }

    // Periodic sync (like Android background refresh, but foreground-safe): refresh metadata every 15 min.
    setInterval(() => {
      refreshBuildMeta();
    }, 15 * 60 * 1000);
  }

  // Start
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }

})();
