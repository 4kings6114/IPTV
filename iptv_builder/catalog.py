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

EN_NEWS = "اخبار - انگلیسی"
SPORT = "ورزشی"
GAMING = "گیمینگ، ورزش‌های الکترونیک و پوکر"

MUS_EN = "موزیک انگلیسی و سایر"
MUS_EU = MUS_EN
MUS_LATAM = MUS_EN
MUS_ME = MUS_EN
MUS_ROCK = "موزیک - راک"
MUS_RETRO = "موزیک - دهه ۷۰ تا ۲۰۰۰ و کلاسیک"
MUS_CONCERT = "موزیک - کنسرت و زنده"
MUS_MTV = "موزیک - MTV"
MUS_HIP = "موزیک - هیپ‌هاپ و رپ"
MUS_OTHER = "موزیک - سایر"

MOV_EN = "فیلم انگلیسی و سایر"
MOV_EU = MOV_EN
MOV_LATAM = MOV_EN
MOV_ME = MOV_EN
MOV_ACT = "فیلم اکشن"
MOV_HOR = "فیلم ترسناک"
MOV_CLASS = "کلاسیک (فیلم و سریال قدیمی)"
SERIES = "سریال و کمدی"

ENT_EN = "سرگرمی انگلیسی و سایر"
ENT_EU = ENT_EN
ENT_LATAM = ENT_EN
ENT_ME = ENT_EN

KIDS_EN = "کارتون انگلیسی و سایر"
KIDS_EU = KIDS_EN
KIDS_LATAM = KIDS_EN
KIDS_ME = KIDS_EN

DOC = "مستند و علمی - انگلیسی"
LIFE = "سبک زندگی، آشپزی و سفر"
ANIMALS = "حیوانات و طبیعت"
OTHER = "سایر"

ORDER = [
    FA_TV,
    FA_MOV,
    FA_MUS,
    FA_NEWS,
    EN_NEWS,
    SPORT,
    GAMING,
    MUS_EN,
    MUS_ROCK,
    MUS_RETRO,
    MUS_CONCERT,
    MUS_MTV,
    MUS_HIP,
    MUS_OTHER,
    MOV_EN,
    MOV_ACT,
    MOV_HOR,
    MOV_CLASS,
    SERIES,
    ENT_EN,
    KIDS_EN,
    DOC,
    LIFE,
    ANIMALS,
    OTHER,
]

SPLIT = {
    "persian.m3u": {FA_TV, FA_MOV, FA_MUS, FA_NEWS},
    "news.m3u": {FA_NEWS, EN_NEWS},
    "music.m3u": {
        FA_MUS,
        MUS_EN,
                    MUS_ROCK,
        MUS_RETRO,
        MUS_CONCERT,
        MUS_MTV,
        MUS_HIP,
        MUS_OTHER,
    },
    "sports.m3u": {SPORT},
    "gaming.m3u": {GAMING},
    "movies.m3u": {FA_MOV, MOV_EN, MOV_EU, MOV_LATAM, MOV_ME, MOV_ACT, MOV_HOR, MOV_CLASS, SERIES},
    "kids.m3u": {KIDS_EN, KIDS_EU, KIDS_LATAM, KIDS_ME},
}


# Language-neutral groups for non-English news and documentaries.
WORLD_NEWS = "اخبار - سایر زبان‌ها"
DOC_OTHER = "مستند و علمی - سایر زبان‌ها"
ORDER.insert(ORDER.index(EN_NEWS) + 1, WORLD_NEWS)
ORDER.insert(ORDER.index(DOC) + 1, DOC_OTHER)
SPLIT["news.m3u"].add(WORLD_NEWS)

# English (LTR) group titles for Smart TVs and players that reverse RTL strings.
ENGLISH_GROUPS: dict[str, str] = {
    FA_TV: "Persian - TV",
    FA_MOV: "Persian - Movies & Series",
    FA_MUS: "Persian - Music",
    FA_NEWS: "News - Persian",
    EN_NEWS: "News - English",
    WORLD_NEWS: "News - International",
    SPORT: "Sports",
    GAMING: "Gaming, Esports & Poker",
    MUS_EN: "Music - English & Other",
    MUS_ROCK: "Music - Rock & Metal",
    MUS_RETRO: "Music - 70s-2000s & Retro",
    MUS_CONCERT: "Music - Concerts & Live",
    MUS_MTV: "Music - MTV",
    MUS_HIP: "Music - Hip-Hop & R&B",
    MUS_OTHER: "Music - Other",
    MOV_EN: "Movies - English & Other",
    MOV_ACT: "Movies - Action",
    MOV_HOR: "Movies - Horror",
    MOV_CLASS: "Movies - Classic",
    SERIES: "Series & Comedy",
    ENT_EN: "Entertainment - English & Other",
    KIDS_EN: "Cartoons - English & Other",
    DOC: "Documentary & Science - English",
    DOC_OTHER: "Documentary & Science - International",
    LIFE: "Lifestyle, Cooking & Travel",
    ANIMALS: "Animals & Nature",
    OTHER: "Other",
    # Separate Indian playlist groups
    "فیلم هندی و بالیوود": "Indian Movies & Bollywood",
    "فیلم هندی": "Indian Movies",
    "موزیک هندی": "Indian Music",
}


# Preserve compatibility with manual playlists and older group overrides.
LEGACY_GROUPS: dict[str, str] = {
    "موزیک - انگلیسی‌زبان": "موزیک انگلیسی و سایر",
    "موزیک - اروپا": "موزیک انگلیسی و سایر",
    "موزیک - آمریکای لاتین": "موزیک انگلیسی و سایر",
    "موزیک - خاورمیانه": "موزیک انگلیسی و سایر",
    "فیلم - انگلیسی‌زبان": "فیلم انگلیسی و سایر",
    "فیلم - اروپا": "فیلم انگلیسی و سایر",
    "فیلم - آمریکای لاتین": "فیلم انگلیسی و سایر",
    "فیلم - خاورمیانه": "فیلم انگلیسی و سایر",
    "سرگرمی - انگلیسی‌زبان": "سرگرمی انگلیسی و سایر",
    "سرگرمی - اروپا": "سرگرمی انگلیسی و سایر",
    "سرگرمی - آمریکای لاتین": "سرگرمی انگلیسی و سایر",
    "سرگرمی - خاورمیانه": "سرگرمی انگلیسی و سایر",
    "کودک و کارتون - انگلیسی‌زبان": "کارتون انگلیسی و سایر",
    "کودک و کارتون - اروپا": "کارتون انگلیسی و سایر",
    "کودک و کارتون - آمریکای لاتین": "کارتون انگلیسی و سایر",
    "کودک و کارتون - خاورمیانه": "کارتون انگلیسی و سایر",
}


def normalize_group(group: str) -> str:
    """Merge legacy regional groups without changing unrelated categories."""
    return LEGACY_GROUPS.get(group, group)
