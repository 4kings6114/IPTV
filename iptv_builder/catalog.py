"""Stable group labels and default geographic policy."""

# فقط این کشورها
ALLOWED_COUNTRIES = {
    "ir",
    "af",
    "us",
    "uk",
    "ca",
    "au",
    "nz",
    "ie",
    "de",
    "fr",
    "es",
    "it",
    "nl",
    "pl",
    "se",
    "no",
    "dk",
    "fi",
    "be",
    "at",
    "ch",
    "pt",
    "gr",
    "cz",
    "ro",
    "hu",
    "ua",
    "ru",
    "tr",
    "mx",
    "br",
    "ar",
    "cl",
    "co",
    "pe",
}

# کشورهای ممنوع (هند + آفریقا و ...)
# گروه‌بندی کشوری فارسی برای ساخت‌های منطقه‌ای (مثل شرق آسیا).
# فقط وقتی فعال می‌شود که country_groups در تنظیمات آمده باشد.
COUNTRY_GROUP_LABELS = {
    "kr": "کرهٔ جنوبی",
    "tw": "تایوان",
    "th": "تایلند",
    "hk": "هنگ‌کنگ",
    "cn": "چین",
    "jp": "ژاپن",
    "mn": "مغولستان",
}

BLOCKED_COUNTRIES = {
    "in",
    "pk",
    "bd",
    "lk",
    "np",
    "bt",
    "mv",  # هند و جنوب آسیا
    "ng",
    "za",
    "eg",
    "ke",
    "gh",
    "tz",
    "ug",
    "et",
    "ma",
    "dz",
    "tn",
    "sn",
    "ci",
    "cm",
    "ao",
    "zw",
    "mz",
    "rw",
    "sd",
    "ly",
    "so",
    "cd",
    "bj",
    "bf",
    "ml",
    "ne",
    "td",
    "cf",
    "ga",
    "cg",
    "bi",
    "mw",
    "zm",
    "na",
    "bw",
    "ls",
    "sz",
    "gm",
    "sl",
    "lr",
    "gn",
    "gw",
    "mr",
    "dj",
    "er",
    "ss",
    "st",
    "sc",
    "km",
    "mg",
    "mu",
    "yt",
    "re",
    "cn",
    "jp",
    "kr",
    "tw",
    "hk",
    "sg",
    "th",
    "vn",
    "id",
    "my",
    "ph",  # آسیای شرقی حذف
}

# کلمات کلیدی برای رد کردن هند / آفریقا / آسیای شرقی ناخواسته
BLOCK_KEYWORDS = [
    "india",
    "indian",
    "bollywood",
    "hindi",
    "bharat",
    "doordarshan",
    "zee ",
    "sony sab",
    "colors tv",
    "star plus",
    "aaj tak",
    "ndtv",
    "africa",
    "african",
    "nigeria",
    "nairobi",
    "lagos",
    "ghana",
    "kenya",
    "ethiopia",
    "tanzania",
    "uganda",
    "senegal",
    "cameroon",
    "south africa",
    "algerian",
    "egyptian",
    "moroccan",
]

# منطقه هر کشور
REGION = {
    "ir": "me",
    "af": "me",
    "us": "en",
    "uk": "en",
    "ca": "en",
    "au": "en",
    "nz": "en",
    "ie": "en",
    "de": "eu",
    "fr": "eu",
    "es": "eu",
    "it": "eu",
    "nl": "eu",
    "pl": "eu",
    "se": "eu",
    "no": "eu",
    "dk": "eu",
    "fi": "eu",
    "be": "eu",
    "at": "eu",
    "ch": "eu",
    "pt": "eu",
    "gr": "eu",
    "cz": "eu",
    "ro": "eu",
    "hu": "eu",
    "ua": "eu",
    "ru": "eu",
    "tr": "me",
    "mx": "latam",
    "br": "latam",
    "ar": "latam",
    "cl": "latam",
    "co": "latam",
    "pe": "latam",
}

# نام گروه‌ها (شبیه mehdi.m3u)
FA_TV = "فارسی - تلویزیون"
FA_MOV = "فارسی - فیلم و سریال"
FA_MUS = "فارسی - موزیک"
FA_NEWS = "اخبار - فارسی"
FA_PROV = "فارسی - استانی و محلی"

EN_NEWS = "اخبار انگلیسی و سایر زبان‌ها"
SPORT = "ورزشی"
GAMING = "esport -poker"

MUS_EN = "موزیک انگلیسی و سایر"
MUS_EU = MUS_EN
MUS_LATAM = MUS_EN
MUS_ME = MUS_EN
MUS_ROCK = "موزیک راک و کلاسیک"
MUS_RETRO = MUS_ROCK
MUS_CONCERT = MUS_ROCK
MUS_MTV = MUS_ROCK
MUS_HIP = MUS_ROCK
MUS_OTHER = MUS_EN

MOV_EN = "فیلم وسریال انگلیسی-سایر"
MOV_EU = MOV_EN
MOV_LATAM = MOV_EN
MOV_ME = MOV_EN
MOV_ACT = "فیلم اکشن"
MOV_HOR = "فیلم ترسناک"
MOV_CLASS = MOV_EN
SERIES = MOV_EN

ENT_EN = "سرگرمی انگلیسی و سایر"
ENT_EU = ENT_EN
ENT_LATAM = ENT_EN
ENT_ME = ENT_EN

KIDS_EN = "کارتون انگلیسی و سایر"
KIDS_EU = KIDS_EN
KIDS_LATAM = KIDS_EN
KIDS_ME = KIDS_EN

DOC = "مستند وعلمی انگلیسی-سایر زبان ها"
LIFE = "سبک زندگی، آشپزی و سفر"
ANIMALS = "حیوانات و طبیعت"
OTHER = "سایر"

ORDER = [
    FA_PROV,
    FA_MOV,
    FA_MUS,
    FA_NEWS,
    EN_NEWS,
    SPORT,
    GAMING,
    MUS_EN,
    MUS_ROCK,
    MOV_EN,
    MOV_ACT,
    MOV_HOR,
    ENT_EN,
    KIDS_EN,
    DOC,
    LIFE,
    ANIMALS,
]

SPLIT = {
    "persian.m3u": {FA_PROV, FA_MOV, FA_MUS, FA_NEWS},
    "news.m3u": {FA_NEWS, EN_NEWS},
    "music.m3u": {
        FA_MUS,
        MUS_EN,
        MUS_ROCK,
    },
    "sports.m3u": {SPORT},
    "gaming.m3u": {GAMING},
    "movies.m3u": {FA_MOV, MOV_EN, MOV_EU, MOV_LATAM, MOV_ME, MOV_ACT, MOV_HOR, MOV_CLASS, SERIES},
    "kids.m3u": {KIDS_EN, KIDS_EU, KIDS_LATAM, KIDS_ME},
}


# Language-neutral groups for non-English news and documentaries.
WORLD_NEWS = EN_NEWS
DOC_OTHER = DOC
SPLIT["news.m3u"].add(WORLD_NEWS)

# English (LTR) group titles for Smart TVs and players that reverse RTL strings.
ENGLISH_GROUPS: dict[str, str] = {
    FA_PROV: "Persian - Provincial & Local",
    FA_MOV: "Persian - Movies & Series",
    FA_MUS: "Persian - Music",
    FA_NEWS: "News - Persian",
    EN_NEWS: "News - English & Other Languages",
    SPORT: "Sports",
    GAMING: "esport -poker",
    MUS_EN: "Music - English & Other",
    MUS_ROCK: "Music - Rock & Classic",
    MOV_EN: "Movies & Series - English & Other",
    MOV_ACT: "Movies - Action",
    MOV_HOR: "Movies - Horror",
    ENT_EN: "Entertainment - English & Other",
    KIDS_EN: "Cartoons - English & Other",
    DOC: "Documentary & Science - English & Other Languages",
    LIFE: "Lifestyle, Cooking & Travel",
    ANIMALS: "Animals & Nature",
    # Separate Indian playlist groups
    "فیلم هندی و بالیوود": "Indian Movies & Bollywood",
    "فیلم هندی": "Indian Movies",
    "موزیک هندی": "Indian Music",
}


# Preserve compatibility with manual playlists and older group overrides.
LEGACY_GROUPS: dict[str, str] = {
    # Deleted groups (Persian - TV merged into Persian Movies & Series;
    # Other merged into Entertainment - English & Other): older manual
    # group-titles and overrides naming them land in the successor group.
    FA_TV: FA_MOV,
    "Persian - TV": FA_MOV,
    OTHER: ENT_EN,
    "Other": ENT_EN,
    "گیمینگ، ورزش‌های الکترونیک و پوکر": GAMING,
    "گیمینگ و پوکر": GAMING,
    "Gaming, Esports & Poker": GAMING,
    "Gaming & Poker": GAMING,
    "فیلم انگلیسی و سایر": MOV_EN,
    "کلاسیک (فیلم و سریال قدیمی)": MOV_EN,
    "سریال و کمدی": MOV_EN,
    "Movies - English & Other": MOV_EN,
    "Movies - Classic": MOV_EN,
    "Series & Comedy": MOV_EN,
    "موزیک - راک": MUS_ROCK,
    "موزیک - دهه ۷۰ تا ۲۰۰۰ و کلاسیک": MUS_ROCK,
    "موزیک - کنسرت و زنده": MUS_ROCK,
    "موزیک - MTV": MUS_ROCK,
    "موزیک - هیپ‌هاپ و رپ": MUS_ROCK,
    "موزیک - سایر": MUS_EN,

    "اخبار - انگلیسی": EN_NEWS,
    "اخبار - سایر زبان‌ها": EN_NEWS,

    "مستند و علمی - انگلیسی": DOC,
    "مستند و علمی - سایر زبان‌ها": DOC,

    "موزیک - انگلیسی‌زبان": "موزیک انگلیسی و سایر",
    "موزیک - اروپا": "موزیک انگلیسی و سایر",
    "موزیک - آمریکای لاتین": "موزیک انگلیسی و سایر",
    "موزیک - خاورمیانه": "موزیک انگلیسی و سایر",
    "فیلم - انگلیسی‌زبان": MOV_EN,
    "فیلم - اروپا": MOV_EN,
    "فیلم - آمریکای لاتین": MOV_EN,
    "فیلم - خاورمیانه": MOV_EN,
    "سرگرمی - انگلیسی‌زبان": "سرگرمی انگلیسی و سایر",
    "سرگرمی - اروپا": "سرگرمی انگلیسی و سایر",
    "سرگرمی - آمریکای لاتین": "سرگرمی انگلیسی و سایر",
    "سرگرمی - خاورمیانه": "سرگرمی انگلیسی و سایر",
    "کودک و کارتون - انگلیسی‌زبان": "کارتون انگلیسی و سایر",
    "کودک و کارتون - اروپا": "کارتون انگلیسی و سایر",
    "کودک و کارتون - آمریکای لاتین": "کارتون انگلیسی و سایر",
    "کودک و کارتون - خاورمیانه": "کارتون انگلیسی و سایر",
}


_GROUP_ALIASES = {name.casefold(): key for key, name in ENGLISH_GROUPS.items()}
_GROUP_ALIASES.update({name.casefold(): key for name, key in LEGACY_GROUPS.items()})


def normalize_group(group: str) -> str:
    """Return a stable built-in key for current and historical bilingual labels."""
    return _GROUP_ALIASES.get(group.strip().casefold(), group)
