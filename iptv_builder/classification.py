"""Classification prefers explicit metadata/overrides over name heuristics."""

import json
import re
from dataclasses import replace
from pathlib import Path

from . import catalog as g
from .config import Settings, Source, country_code, http_url
from .m3u import Channel, base_name, country_from_tvg, parse, stable_id
from .source_identity import normalize_source_identity

_LANGUAGE_ALIASES = {
    "persian": "fa",
    "farsi": "fa",
    "فارسی": "fa",
    "پارسی": "fa",
    "fas": "fa",
    "per": "fa",
    "english": "en",
    "eng": "en",
    "arabic": "ar",
    "ara": "ar",
    "spanish": "es",
    "spa": "es",
    "german": "de",
    "deu": "de",
    "ger": "de",
    "french": "fr",
    "fra": "fr",
    "fre": "fr",
    "polish": "pl",
    "pol": "pl",
    "portuguese": "pt",
    "por": "pt",
    "pashto": "ps",
    "pus": "ps",
    "dari": "fa",
    "دری": "fa",
    "prs": "fa",
    "prd": "fa",
    "turkish": "tr",
    "tur": "tr",
    "azerbaijani": "az",
    "aze": "az",
    "armenian": "hy",
    "hye": "hy",
    "irish": "ga",
    "gle": "ga",
    "maori": "mi",
    "mri": "mi",
    "korean": "ko",
    "kor": "ko",
    "thai": "th",
    "tha": "th",
    "amharic": "am",
    "amh": "am",
    "italian": "it",
    "ita": "it",
    "russian": "ru",
    "rus": "ru",
    "romanian": "ro",
    "ron": "ro",
    "rum": "ro",
    "czech": "cs",
    "ces": "cs",
    "cze": "cs",
    "czh": "cs",
    "dutch": "nl",
    "nld": "nl",
    "dut": "nl",
    "swedish": "sv",
    "swe": "sv",
    "greek": "el",
    "ell": "el",
    "gre": "el",
    "hungarian": "hu",
    "hun": "hu",
    "ukrainian": "uk",
    "ukr": "uk",
    "bulgarian": "bul",
    "bul": "bul",
    "albanian": "sqi",
    "sqi": "sqi",
    "alb": "sqi",
    "vietnamese": "vie",
    "vie": "vie",
    "chinese": "zho",
    "zho": "zho",
    "chi": "zho",
    "hindi": "hi",
    "hin": "hi",
    "हिन्दी": "hi",
    "bengali": "ben",
    "bangla": "ben",
    "ben": "ben",
    "punjabi": "pan",
    "panjabi": "pan",
    "pan": "pan",
    "tamil": "tam",
    "tam": "tam",
    "malayalam": "mal",
    "mal": "mal",
    "urdu": "urd",
    "urd": "urd",
    "telugu": "tel",
    "tel": "tel",
    "gujarati": "guj",
    "guj": "guj",
    "marathi": "mar",
    "mar": "mar",
    "kannada": "kan",
    "kan": "kan",
}


def language_code(value: str) -> str:
    first = re.split(r"[,;/]", value.lower())[0].strip()
    return _LANGUAGE_ALIASES.get(first, first.split("-")[0])


def override_id(value: str) -> str:
    stem, separator, variant = value.strip().casefold().partition("@")
    return stable_id(stem) + (separator + variant if separator else "")


def load_overrides(path: Path) -> dict:
    if not path.exists():
        return {"channels": {}, "names": {}}
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict) or set(data) - {"channels", "names"}:
        raise ValueError("overrides must contain only 'channels' and 'names'")
    result = {"channels": {}, "names": {}}
    for section in result:
        mapping = data.get(section, {})
        if not isinstance(mapping, dict):
            raise ValueError(f"overrides.{section} must be an object")
        for key, item in mapping.items():
            if not isinstance(item, dict) or set(item) - {
                "name",
                "group",
                "language",
                "country",
                "disabled",
                "logo",
                "category",
            }:
                raise ValueError(f"Invalid override for {key}")
            for field, value in item.items():
                if field == "disabled":
                    if type(value) is not bool:
                        raise ValueError(f"disabled for {key} must be a boolean")
                elif (
                    not isinstance(value, str)
                    or not value.strip()
                    or any(char in value for char in '\r\n"')
                ):
                    raise ValueError(f"Invalid {field} override for {key}")
            if "country" in item and not re.fullmatch(r"[a-zA-Z]{2}", item["country"]):
                raise ValueError(f"Invalid country override for {key}")
            if "logo" in item and not http_url(item["logo"]):
                raise ValueError(f"Invalid logo URL override for {key}")
            normalized = override_id(key) if section == "channels" else base_name(key)
            result[section][normalized] = item
    return result


def load_excludes(path: Path) -> tuple[set[str], set[str]]:
    names, urls = set(), set()
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#"):
                if line.lower().startswith(("http://", "https://")):
                    urls.add(line)
                else:
                    names.add(line.casefold())
    return names, urls


def override_for(channel: Channel, overrides: dict) -> dict:
    result = dict(overrides["names"].get(base_name(channel.name), {}))
    identifier = override_id(channel.channel_id)
    result.update(overrides["channels"].get(identifier.split("@", 1)[0], {}))
    result.update(overrides["channels"].get(identifier, {}))
    return result


# Iranian provincial and local IRIB networks get their own group so viewers can
# find every provincial channel in one place instead of hunting through
# «فارسی - تلویزیون». Curated from the official IRIB network list (provincial
# stations such as سهند/سبلان/افلاک, the local centres آبادان/کیش/مهاباد and
# the newer internet provincial channels کارون/مکران).
PROVINCIAL_NAMES: frozenset[str] = frozenset(
    {
        "abadan tv",
        "aflak tv",
        "aftab tv",
        "alborz tv",
        "atrak tv",
        "baran tv",
        "boushehr tv",
        "dena tv",
        "eshragh network",
        "fars tv",
        "hamedan tv",
        "hamoon tv",
        "ilam tv",
        "irib tv5 (tehran)",
        "isfahan tv",
        "jahanbin tv",
        "karoon tv",
        "kerman tv",
        "khalij-e fars tv",
        "khavaran tv",
        "khorasan razavi tv",
        "khozestan tv",
        "kish tv",
        "kordestan tv",
        "mahabad tv",
        "makran | شبکه مکران",
        "noor tv",
        "qazvin tv",
        "sabalan tv",
        "sabz tv",
        "sahand tv",
        "semnan tv",
        "tabarestan tv",
        "tehran tv",
        "west azerbaijan tv",
        "yazd tv",
        "zagros tv",
    }
)

# Stable tvg-id stems (casefolded) for the same networks, so an alias or a
# renamed display name still lands in the provincial group.
PROVINCIAL_IDS: frozenset[str] = frozenset(
    {
        "abadantv.ir",
        "aflaktv.ir",
        "aftabtv.ir",
        "alborztv.ir",
        "atraktv.ir",
        "barantv.ir",
        "boushehrtv.ir",
        "denatv.ir",
        "eshraghnetwork.ir",
        "farstv.ir",
        "hamedantv.ir",
        "hamoontv.ir",
        "ilamtv.ir",
        "irib5.ir",
        "isfahantv.ir",
        "jahanbintv.ir",
        "karoontv.ir",
        "kermantv.ir",
        "khalijefarstv.ir",
        "khavarantv.ir",
        "khorasanrazavitv.ir",
        "khozestantv.ir",
        "kishtv.ir",
        "kordestantv.ir",
        "mahabadtv.ir",
        "makrantv.ir",
        "noortv.ir",
        "qazvintv.ir",
        "sabalantv.ir",
        "sabztv.ir",
        "sahandtv.ir",
        "semnantv.ir",
        "tabarestantv.ir",
        "tehrantv.ir",
        "westazerbaijantv.ir",
        "yazdtv.ir",
        "zagrostv.ir",
    }
)


def is_provincial(name: str, channel_id: str = "") -> bool:
    """True for Iranian provincial/local IRIB networks, by name or tvg-id."""
    if base_name(name) in PROVINCIAL_NAMES:
        return True
    if channel_id:
        stem = stable_id(channel_id).split("@", 1)[0]
        return stem in PROVINCIAL_IDS
    return False


def infer_language(name: str, explicit: str = "") -> str:
    if explicit:
        return language_code(explicit)
    lower = name.casefold()
    if re.search(r"\b(?:arabic|arab|العربية)\b", lower):
        return "ar"
    if re.search(r"\b(?:english|press\s+tv)\b", lower):
        return "en"
    if re.search(r"\b(?:hispan\s*tv|espa[ñn]ol)\b", lower):
        return "es"
    if re.search(
        r"\b(?:irib\w*|irinn\d*|iran|persian|farsi|tehran|ifilm\w*|manoto|gem\s*tv|avang|navahang|namayesh|tamasha|nasim)\b",
        lower,
    ):
        return "fa"
    return ""


def _topic(value: str, metadata: bool = False) -> str:
    lower = value.casefold()
    # Name expressions use token boundaries: 'Express' must never match 'press'.
    patterns = (
        (
            "news",
            r"\b(?:news|ntd\s+tv|cnn|euronews|irinn\d*|cgtn|press\s+tv|iran\s+international|bbc\s+persian|al\s+jazeera|france\s*24)\b|اخبار|خبر",
        ),
        (
            "gaming",
            r"\b(?:pokergo|poker|world\s+poker\s+tour|triton\s+poker|wsop|wpt|e-?sports?|dota\s*2|counter[\s-]?strike|cs2|cs:?go|valorant|gametoon|ginx|team\s+liquid|video\s+game\w*|game[\s-]+stream\w*|gaming[\s-]+stream\w*|streaming[\s-]+games?|gameplay|pixel\s+world|sensical\s+gaming|super!\s*gaming|ign\s+video\s+games|estv\s+esports|pocket\.watch\s+game-?on|dungeons\s*&\s*dragons\s+adventures|gaming)\b|گیمینگ|ورزش‌های الکترونیک|پوکر",
        ),
        (
            "sport",
            r"\b(?:sports?|sport2u|sportoutdoor\w*|espn\w*|football|soccer|nba|nfl|mlb|nhl|olymp\w*|mma|ufc|boxing|wrestling|motorsport|monster\s+jam|top\s+gear)\b|ورزش",
        ),
        (
            "kids",
            r"\b(?:kids?|children|child|cartoon\w*|disney\w*|nickelodeon|nick\s+jr|boomerang|anime|cbeebies|ducktv|cula4|spongebob|rugrats|icarly|victorious|zoey\s+101|yu-gi-oh|teenage\s+mutant|fantagenitori)\b|(?:^|\s)super!\s|کودک|کارتون",
        ),
        (
            "animals",
            r"\b(?:animals?|nature|naturescape|wildlife|nat\s*geo|national\s+geographic|pet\s+collective)\b|حیوانات|طبیعت",
        ),
        (
            "documentary",
            r"\b(?:doc|docs|documentary|documentaries|discovery|history|storia|science|education|forensic)\b|مستند|علمی",
        ),
        (
            "lifestyle",
            r"\b(?:lifestyle|cooking|food|travel|viaggi|home|garden|fashion|boat\s+show|case\s+pazzesche|fireplace|affare\s+fatto)\b|آشپزی|سبک زندگی|سفر",
        ),
    )
    for topic, pattern in patterns:
        if re.search(pattern, lower):
            return topic
    if not metadata:
        if re.search(
            r"\b(?:concerts?|conciertos|qello|iconcerts?|live\s*music|livexlive|radio\s+italia\s+live|mezzo|medici\.?tv|stingray\s*(?:classica|cmusic|djazz)|magenta\s*musik|qwest\s*tv|unplugged|festival\s*4k|clubbing\s*tv)\b",
            lower,
        ):
            return "concert"
        if re.search(
            r"\b(?:rock|metal|heavy\s*metal|hard\s*rock|punk\s*rock|grunge|metaleitor\w*|kerrang|scuzz|headbanger\w*|radio\s*freccia|virgin\s*radio|rock\s*antenne|rolling\s+stones)\b",
            lower,
        ):
            return "rock"
        if re.search(
            r"\b(?:hip[\s-]?hop|hiphop|allhiphop|hiptv|rap|r\s*&\s*b|rnb|trace\s+urban|def\s+jam|skyrock|yo!\s*mtv|mtv\s+flow\s+latino|bet\s+(?:jams|soul)|soul\s+storm|ocko\s+black|reggaeton|breakfast\s+club)\b",
            lower,
        ):
            return "hiphop"
        if re.search(r"\bmtv\w*\b", lower):
            return "mtv"
        if re.search(
            r"(?:\b(?:now|that'?s|vevo|xite)\s*['’]?(?:60|70|80|90|00|2k|2000)s?|\b(?:vevo\s+r[eé]tro|00s\s*replay|flashback\s*70s|remember\s*the\s*80s|everything\s*['’]?80s|nothin'?\s*but\s*90s|jukebox\s*oldies|italo\s*disco|greatest\s*hits|stingray\s*(?:y2k|nostalgie|franco\s*retro|pop\s*mexicano\s*80s)|bridge\s*classic|bet\s*throwbacks|vevo\s*country\s*rewind|rewind\s*tv)\b)",
            lower,
        ):
            return "retro"
    # Movie names take precedence over generic words like 'Hits'.
    for topic, pattern in (
        ("horror", r"\b(?:horror|terror|scream)\b|ترسناک"),
        ("action", r"\b(?:action|thrillers?|crime\s+movies?|car\s+chase|flicks\s+of\s+fury)\b|اکشن"),
        (
            "classic",
            r"\b(?:classic|vintage|retro\s+cinema|westerns?|cult\s+films?|70s\s+cinema|80s\s+rewind|90s\s+throwback)\b|کلاسیک",
        ),
        (
            "series",
            r"\b(?:series|serial|comedy|sitcom|soap|drama|telenovelas?|axn\s+white|people\s+are\s+awesome|fail\s*army|doctor\s+who|macgyver|south\s+park|just\s+for\s+laughs|scherzi|ridiculousness|jersey\s+shore|geordie\s+shore|ex\s+on\s+the\s+beach|teen\s+mom|catfish|pimp\s+my\s+ride|settimo\s+cielo|cobra\s+11|renegade|andromeda|mutant\s+x|sanctuary|tot[oò])\b|سریال|کمدی",
        ),
        (
            "movies",
            r"\b(?:movies?|cinema|film\w*|ifilm\w*|hollywood|hbo\w*|cinemax\w*|amc|the\s+asylum|romance|fantastic|namayesh|tamasha)\b|فیلم",
        ),
        (
            "music",
            r"\b(?:music|radio|hits|vevo|vh1|k-pop|lounge|canzoni|clubbing|avang|navahang)\b|موزیک|موسیقی",
        ),
    ):
        if re.search(pattern, lower):
            return topic
    return ""


_SPECIFIC_NAME_TOPICS = frozenset(
    {
        "horror",
        "action",
        "classic",
        "series",
        "documentary",
        "kids",
        "animals",
        "lifestyle",
        "gaming",
        "sport",
        "mtv",
        "rock",
        "retro",
        "concert",
        "hiphop",
    }
)
_SPECIFIC_MUSIC_TOPICS = frozenset({"mtv", "rock", "retro", "concert", "hiphop"})
_LANG_FALLBACK_REGION = {
    "es": "latam",
    "pt": "latam",
    "ar": "me",
    "tr": "me",
    "az": "me",
    "ps": "me",
    "hy": "eu",
    "ga": "eu",
    "mi": "en",
    "it": "eu",
    "fr": "eu",
    "de": "eu",
    "ru": "eu",
    "pl": "eu",
    "ro": "eu",
    "hu": "eu",
    "nl": "eu",
    "sv": "eu",
    "el": "eu",
    "cs": "eu",
    "uk": "eu",
    "bul": "eu",
    "sqi": "eu",
}


def classify(name: str, code: str = "", language: str = "", category: str = "", channel_id: str = "") -> str:
    language = infer_language(name, language)
    region = g.REGION.get(country_code(code), "other")
    # Explicit non-English language beats an English-speaking country's default.
    english = language == "en" or (not language and region == "en")
    if region == "en" and language and language != "en":
        region = "other"
    meta_topic = _topic(category, metadata=True)
    name_topic = _topic(name)
    if meta_topic == "movies" and name_topic in _SPECIFIC_NAME_TOPICS:
        topic = name_topic
    elif meta_topic == "music" and name_topic in _SPECIFIC_MUSIC_TOPICS:
        topic = name_topic
    elif name_topic == "gaming" and meta_topic in {"", "sport", "kids"}:
        topic = "gaming"
    else:
        topic = meta_topic or name_topic
    if language == "fa":
        if is_provincial(name, channel_id):
            return g.FA_PROV
        if topic == "news":
            return g.FA_NEWS
        if topic in {"movies", "series", "classic", "horror", "action"}:
            return g.FA_MOV
        if topic in {"music", "mtv", "rock", "retro", "concert", "hiphop"}:
            return g.FA_MUS
        if not topic:
            # Persian - TV was merged into Persian - Movies & Series.
            return g.FA_MOV
    if topic == "news":
        return g.EN_NEWS if english else g.WORLD_NEWS
    if topic == "gaming":
        return g.GAMING
    if topic == "sport":
        return g.SPORT
    if topic == "animals":
        return g.ANIMALS
    if topic == "documentary":
        return g.DOC if english else g.DOC_OTHER
    if topic == "lifestyle":
        return g.LIFE
    if topic in {"mtv", "rock", "retro", "concert", "hiphop", "horror", "action", "classic", "series"}:
        return {
            "mtv": g.MUS_MTV,
            "rock": g.MUS_ROCK,
            "retro": g.MUS_RETRO,
            "concert": g.MUS_CONCERT,
            "hiphop": g.MUS_HIP,
            "horror": g.MOV_HOR,
            "action": g.MOV_ACT,
            "classic": g.MOV_CLASS,
            "series": g.SERIES,
        }[topic]
    if topic == "music":
        return {"en": g.MUS_EN, "eu": g.MUS_EU, "latam": g.MUS_LATAM, "me": g.MUS_ME}.get(
            region, g.MUS_OTHER
        )
    fallback_region = region if region != "other" else _LANG_FALLBACK_REGION.get(language, "other")
    if topic == "movies":
        if fallback_region in {"en", "eu", "latam", "me"}:
            return {"en": g.MOV_EN, "eu": g.MOV_EU, "latam": g.MOV_LATAM, "me": g.MOV_ME}[fallback_region]
        if (not language and not country_code(code)) or "pluto tv" in name.casefold():
            return g.MOV_EN
        return g.ENT_EN
    if topic == "kids":
        if fallback_region in {"en", "eu", "latam", "me"}:
            return {"en": g.KIDS_EN, "eu": g.KIDS_EU, "latam": g.KIDS_LATAM, "me": g.KIDS_ME}[fallback_region]
        if "– pluto tv" in name.casefold():
            return g.KIDS_EU
        if not language and not country_code(code):
            return g.KIDS_EN
        return g.ENT_EN
    return {"en": g.ENT_EN, "eu": g.ENT_EU, "latam": g.ENT_LATAM, "me": g.ENT_ME}.get(
        fallback_region, g.ENT_EU if "– pluto tv" in name.casefold() else g.ENT_EN
    )


_PLUTO_CHANNEL_RE = re.compile(
    r"^https?://[^/\s]*pluto\.tv/[^?#\s]*/channel/([0-9a-f]{24})(?:/|\?|$)", re.I
)
_JMP2_FAST_RE = re.compile(
    r"^https?://jmp2\.uk/(plu|stvp|rok|plex)-([A-Za-z0-9]{4,32})(?:\.m3u8)?(?:/|\?|$)", re.I
)


def infer_fast_tvg_id(url: str) -> str:
    """Extract an authoritative provider channel ID strictly from known FAST URL paths."""
    raw = (url or "").strip()
    if not raw:
        return ""
    pluto = _PLUTO_CHANNEL_RE.match(raw)
    if pluto:
        return pluto.group(1).lower()
    jmp = _JMP2_FAST_RE.match(raw)
    if jmp:
        kind, token = jmp.group(1).lower(), jmp.group(2)
        if kind in {"plu", "plex"} and re.fullmatch(r"[0-9a-f]{24}", token, re.I):
            return token.lower()
        if kind == "stvp" and re.fullmatch(r"[A-Za-z0-9]{6,20}", token):
            return token.upper()
        if kind == "rok" and token.isdigit():
            return token
    return ""


def prepare_channels(
    text: str,
    source: Source,
    settings: Settings,
    overrides: dict,
    excludes: tuple[set[str], set[str]],
    manual: bool = False,
    reference=None,
    allowed_identities: set[str] | None = None,
) -> list[Channel]:
    names, urls = excludes
    result = []
    for original in parse(text, source.url, manual):
        channel = original if manual else normalize_source_identity(original)
        if not channel.channel_id and not channel.attrs.get("tvg-id"):
            inferred_id = infer_fast_tvg_id(channel.request_url)
            if inferred_id:
                channel = channel.with_attribute("tvg-id", inferred_id)
        override = override_for(channel, overrides)
        if override.get("disabled"):
            continue
        metadata = reference.lookup(channel) if reference else {}
        if "name" in override:
            channel = channel.renamed(override["name"])
        elif metadata.get("name") and not manual:
            from .m3u import res_of

            resolution = res_of(channel.name)
            name = metadata["name"]
            if resolution and not res_of(name):
                name += f" ({resolution}p)"
            channel = channel.renamed(name)
        # Invalid upstream logos should not shadow a verified reference logo.
        # Preserve a valid manual/source logo rather than guessing from names.
        source_logo = channel.attrs.get("tvg-logo", "")
        if source_logo.startswith("https://4kings6114.github.io/IPTV/icons/"):
            source_logo = ""
        logos = (
            override.get("logo", ""),
            source_logo,
            metadata.get("logo", ""),
        )
        logo = next(
            (
                value
                for value in logos
                if isinstance(value, str) and http_url(value) and '"' not in value
            ),
            "",
        )
        if logo:
            channel = channel.with_attribute("tvg-logo", logo)
        elif channel.attrs.get("tvg-logo"):
            channel = channel.with_attribute("tvg-logo", "")
        attrs = channel.attrs
        code = country_code(
            override.get("country")
            or country_from_tvg(channel.channel_id)
            or re.split(r"[,;]", attrs.get("tvg-country", ""))[0]
            or metadata.get("country")
            or source.country
        )
        if code and (code not in settings.allowed_countries or code in settings.blocked_countries):
            continue
        if not code and not (manual or source.allow_unknown_country):
            continue
        if channel.url in urls or channel.request_url in urls:
            continue
        candidates = (original.name.casefold(), channel.name.casefold())
        if any(
            word and word.casefold() in name
            for word in (*settings.blocked_keywords, *names)
            for name in candidates
        ):
            continue
        if code:
            channel = channel.with_attribute("tvg-country", code)
        language = (
            override.get("language")
            or attrs.get("tvg-language")
            or metadata.get("language")
            or source.language
        )
        if language:
            normalized_lang = language_code(language)
            if not manual and normalized_lang in settings.blocked_languages:
                continue
            channel = channel.with_attribute("tvg-language", normalized_lang)
        elif not manual and settings.blocked_languages:
            if infer_language(channel.name, "") in settings.blocked_languages:
                continue
        group = override.get("group") or (attrs.get("group-title") if manual else "")
        if not group:
            group = classify(
                channel.name,
                code,
                language,
                override.get("category")
                or metadata.get("category")
                or attrs.get("group-title", ""),
                channel_id=channel.channel_id,
            )
        elif (
            manual
            and not override.get("group")
            and (language_code(language) if language else infer_language(channel.name, "")) == "fa"
            and is_provincial(channel.name, channel.channel_id)
        ):
            # A manual group-title must not scatter provincial networks away
            # from their dedicated group; an explicit override still wins.
            group = g.FA_PROV
        # Region-scoped builds (e.g. East Asia) group channels by country with a
        # Persian label instead of the topic classification. Inactive by default.
        if code and code in settings.country_groups:
            group = g.COUNTRY_GROUP_LABELS.get(code, group)
        # Resolve conflicting classifications across duplicate source entries:
        # explicit group override > manual group > upstream/override language
        # > source language hint > name-only inference.
        priority = (
            4
            if override.get("group")
            else 3
            if manual and attrs.get("group-title")
            else 2
            if override.get("language") or attrs.get("tvg-language") or metadata.get("language")
            else 1
            if source.language
            else 0
        )
        prepared = replace(
            channel.with_group(g.normalize_group(group)), metadata_priority=priority
        )
        if allowed_identities is None or prepared.identity in allowed_identities:
            result.append(prepared)
    return result
