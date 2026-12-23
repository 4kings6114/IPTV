"""Bounded standard-library clients. Never log token-bearing request URLs."""

import json
import re
import time
from http.client import HTTPException
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, Request, build_opener


class ServiceError(RuntimeError):
    def __init__(self, service, code=0, retry_after=30):
        self.service, self.code = service, code
        self.retry_after = max(5, min(3600, retry_after))
        # Do NOT retain the original exception/URL/response body in a message.
        super().__init__(
            f"{service}: HTTP {code}" if code else f"{service}: connection/response error"
        )


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def request_bytes(
    service,
    url,
    *,
    body=None,
    headers=None,
    method=None,
    maximum=2 * 1024 * 1024,
    timeout=35,
):
    req_headers = {"User-Agent": "IPTV-Local-Bot/1.0"}
    if headers:
        req_headers.update(headers)
    request = Request(url, data=body, headers=req_headers, method=method)
    deadline = time.monotonic() + timeout
    try:
        # No redirects: do not forward Telegram or GitHub tokens to another endpoint.
        with build_opener(NoRedirect()).open(request, timeout=timeout) as response:
            chunks, size = [], 0
            while True:
                if time.monotonic() > deadline:
                    raise ServiceError(service)
                chunk = response.read(min(65536, maximum - size + 1))
                if not chunk:
                    break
                chunks.append(chunk)
                size += len(chunk)
                if size > maximum:
                    raise ServiceError(service)
            return b"".join(chunks)
    except HTTPError as error:
        code = error.code
        wait = 900 if service == "GitHub" and code in {403, 429} else 30
        try:
            wait = int(error.headers.get("Retry-After", wait))
        except (ValueError, TypeError):
            pass
        if service == "Telegram" and code == 429:
            try:
                data = json.loads(error.read(65536))
                delay = data.get("parameters", {}).get("retry_after")
                if type(delay) is int:
                    wait = delay
            except (OSError, ValueError, AttributeError, HTTPException):
                pass
        error.close()
        raise ServiceError(service, code, wait) from None
    except (URLError, OSError, ValueError, HTTPException):
        raise ServiceError(service) from None


def request_json(
    service, url, *, payload=None, extra_headers=None, maximum=2 * 1024 * 1024, timeout=35
):
    headers = {"Accept": "application/vnd.github.raw+json"}
    if payload is not None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
        headers["Accept"] = "application/json"
    else:
        body = None
    if extra_headers:
        headers.update(extra_headers)
    raw = request_bytes(service, url, body=body, headers=headers, maximum=maximum, timeout=timeout)
    try:
        return json.loads(raw)
    except ValueError:
        raise ServiceError(service) from None


def text_chunks(text, limit=1800):
    """1800 Python characters are <=3600 Telegram UTF-16 code units."""
    while len(text) > limit:
        split = text.rfind("\n", 0, limit)
        if split < limit // 2:
            split = limit
        yield text[:split]
        text = text[split:].lstrip("\n")
    if text:
        yield text


class Telegram:
    def __init__(self, token):
        self._base = f"https://api.telegram.org/bot{token}/"

    def call(self, method, payload):
        result = request_json("Telegram", self._base + method, payload=payload)
        if not isinstance(result, dict) or result.get("ok") is not True:
            data = result if isinstance(result, dict) else {}
            parameters = data.get("parameters", {})
            wait = parameters.get("retry_after", 30) if isinstance(parameters, dict) else 30
            if type(wait) is not int:
                wait = 30
            code = data.get("error_code", 0)
            raise ServiceError("Telegram", code if type(code) is int else 0, wait)
        return result.get("result")

    def send(self, chat_id, text, keyboard=None):
        for chunk in text_chunks(text):
            payload = {"chat_id": chat_id, "text": chunk, "disable_web_page_preview": True}
            if keyboard:
                payload["reply_markup"] = keyboard
            self.call("sendMessage", payload)

    def edit_message(self, chat_id, message_id, text, keyboard=None):
        chunk = next(text_chunks(text), "")
        payload = {
            "chat_id": chat_id,
            "message_id": message_id,
            "text": chunk,
            "disable_web_page_preview": True,
        }
        if keyboard:
            payload["reply_markup"] = keyboard
        self.call("editMessageText", payload)

    def answer_callback(self, callback_query_id, text=""):
        payload = {"callback_query_id": str(callback_query_id)}
        if text:
            payload["text"] = str(text)[:180]
        self.call("answerCallbackQuery", payload)

    def send_document(self, chat_id, filename, data, caption=""):
        safe_name = re.sub(r"[^A-Za-z0-9._-]+", "_", str(filename)).lstrip(".") or "playlist.m3u"
        if not isinstance(data, (bytes, bytearray)) or len(data) > 4 * 1024 * 1024:
            raise ServiceError("Telegram")
        boundary = f"----IPTVBot{int(time.time() * 1000)}"
        parts = [
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n{chat_id}\r\n".encode(),
        ]
        if caption:
            parts.append(
                f"--{boundary}\r\nContent-Disposition: form-data; name=\"caption\"\r\n\r\n{caption[:900]}\r\n".encode()
            )
        if safe_name.endswith(".txt"):
            content_type = "text/plain; charset=utf-8"
        elif safe_name.endswith(".json"):
            content_type = "application/json"
        else:
            content_type = "audio/x-mpegurl"
        parts.append(
            (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="document"; filename="{safe_name}"\r\n'
                f"Content-Type: {content_type}\r\n\r\n"
            ).encode()
        )
        parts.append(bytes(data))
        parts.append(f"\r\n--{boundary}--\r\n".encode())
        body = b"".join(parts)
        raw = request_bytes(
            "Telegram",
            self._base + "sendDocument",
            body=body,
            headers={
                "Content-Type": f"multipart/form-data; boundary={boundary}",
                "Accept": "application/json",
            },
            timeout=60,
        )
        try:
            result = json.loads(raw)
        except ValueError:
            raise ServiceError("Telegram") from None
        if not isinstance(result, dict) or result.get("ok") is not True:
            raise ServiceError("Telegram")
        return result.get("result")

    def send_photo(self, chat_id, filename, data, caption=""):
        safe_name = re.sub(r"[^A-Za-z0-9._-]+", "_", str(filename)).lstrip(".") or "frame.jpg"
        if not isinstance(data, (bytes, bytearray)) or not (0 < len(data) <= 2 * 1024 * 1024):
            raise ServiceError("Telegram")
        boundary = f"----IPTVBotImg{int(time.time() * 1000)}"
        parts = [
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n{chat_id}\r\n".encode(),
        ]
        if caption:
            parts.append(
                f"--{boundary}\r\nContent-Disposition: form-data; name=\"caption\"\r\n\r\n{caption[:950]}\r\n".encode()
            )
        parts.append(
            (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="photo"; filename="{safe_name}"\r\n'
                f"Content-Type: image/jpeg\r\n\r\n"
            ).encode()
        )
        parts.append(bytes(data))
        parts.append(f"\r\n--{boundary}--\r\n".encode())
        body = b"".join(parts)
        raw = request_bytes(
            "Telegram",
            self._base + "sendPhoto",
            body=body,
            headers={
                "Content-Type": f"multipart/form-data; boundary={boundary}",
                "Accept": "application/json",
            },
            timeout=60,
        )
        try:
            result = json.loads(raw)
        except ValueError:
            raise ServiceError("Telegram") from None
        if not isinstance(result, dict) or result.get("ok") is not True:
            raise ServiceError("Telegram")
        return result.get("result")

    def send_video(self, chat_id, filename, data, caption="", duration=0):
        safe_name = re.sub(r"[^A-Za-z0-9._-]+", "_", str(filename)).lstrip(".") or "clip.mp4"
        if not isinstance(data, (bytes, bytearray)) or not (0 < len(data) <= 12 * 1024 * 1024):
            raise ServiceError("Telegram")
        boundary = f"----IPTVBotVid{int(time.time() * 1000)}"
        parts = [
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n{chat_id}\r\n".encode(),
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"supports_streaming\"\r\n\r\ntrue\r\n".encode(),
        ]
        if type(duration) is int and 1 <= duration <= 60:
            parts.append(
                f"--{boundary}\r\nContent-Disposition: form-data; name=\"duration\"\r\n\r\n{duration}\r\n".encode()
            )
        if caption:
            parts.append(
                f"--{boundary}\r\nContent-Disposition: form-data; name=\"caption\"\r\n\r\n{caption[:950]}\r\n".encode()
            )
        parts.append(
            (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="video"; filename="{safe_name}"\r\n'
                f"Content-Type: video/mp4\r\n\r\n"
            ).encode()
        )
        parts.append(bytes(data))
        parts.append(f"\r\n--{boundary}--\r\n".encode())
        body = b"".join(parts)
        raw = request_bytes(
            "Telegram",
            self._base + "sendVideo",
            body=body,
            headers={
                "Content-Type": f"multipart/form-data; boundary={boundary}",
                "Accept": "application/json",
            },
            timeout=90,
        )
        try:
            result = json.loads(raw)
        except ValueError:
            raise ServiceError("Telegram") from None
        if not isinstance(result, dict) or result.get("ok") is not True:
            raise ServiceError("Telegram")
        return result.get("result")

    def updates(self, offset):
        result = self.call(
            "getUpdates",
            {
                "offset": offset,
                "timeout": 20,
                "limit": 50,
                "allowed_updates": ["message", "callback_query"],
            },
        )
        if not isinstance(result, list):
            raise ServiceError("Telegram")
        return result


def _version_key(tag):
    """Numeric ordering key for a release tag, e.g. desktop-v1.14.4 -> (1, 14, 4)."""
    match = re.search(r"(\d+(?:\.\d+)*)", tag or "")
    if not match:
        return ()
    return tuple(int(part) for part in match.group(1).split("."))


def _pick_android_asset(names):
    """Mainstream APK preference: non-FOSS universal first, then non-FOSS, then any."""
    apks = [name for name in names if name.lower().endswith(".apk")]
    non_foss = [name for name in apks if "foss" not in name.lower()]
    for pool in (
        [name for name in non_foss if "universal" in name.lower()],
        non_foss,
        [name for name in apks if "universal" in name.lower()],
        apks,
    ):
        if pool:
            return pool[0]
    return None


def _pick_windows_asset(names):
    exes = [name for name in names if name.lower().endswith(".exe")]
    for pool in ([name for name in exes if "setup" in name.lower()], exes):
        if pool:
            return pool[0]
    return None


class GitHub:
    def __init__(self, config):
        self.config = config
        self.base = f"https://api.github.com/repos/{config.repository}"
        self._release_cache = None
        self._release_cache_at = 0

    def _api_auth(self):
        token = getattr(self.config, "github_token", "") or ""
        if not token:
            return None
        return {
            "Authorization": f"Bearer {token}",
            "X-GitHub-Api-Version": "2022-11-28",
        }

    def commits(self, *, with_messages=False):
        query = urlencode({"path": "build_summary.json", "sha": self.config.branch, "per_page": 20})
        auth = self._api_auth()
        rows = (
            request_json("GitHub", f"{self.base}/commits?{query}", extra_headers=auth)
            if auth
            else request_json("GitHub", f"{self.base}/commits?{query}")
        )
        if not isinstance(rows, list) or any(
            not isinstance(row, dict)
            or not isinstance(row.get("sha"), str)
            or not re.fullmatch(r"[0-9a-f]{40}", row["sha"])
            for row in rows
        ):
            raise ServiceError("GitHub")
        if not with_messages:
            return [row["sha"] for row in rows]
        out = []
        for row in rows:
            commit = row.get("commit")
            message = commit.get("message") if isinstance(commit, dict) else ""
            subject = str(message).split("\n", 1)[0].strip() if message else ""
            subject = "".join(ch for ch in subject if ord(ch) >= 32)[:200]
            out.append({"sha": row["sha"], "subject": subject})
        return out

    def report(self, sha):
        if not re.fullmatch(r"[0-9a-f]{40}", sha):
            raise ServiceError("GitHub")
        query = urlencode({"ref": sha})
        # Lightweight summary report committed to main (raw media type keeps >1 MiB safe).
        kwargs = {"maximum": 8 * 1024 * 1024, "timeout": 60}
        auth = self._api_auth()
        if auth:
            kwargs["extra_headers"] = auth
        return request_json(
            "GitHub",
            f"{self.base}/contents/build_summary.json?{query}",
            **kwargs,
        )

    def important_channels(self):
        query = urlencode({"ref": self.config.branch})
        kwargs = {"maximum": 65536, "timeout": 30}
        auth = self._api_auth()
        if auth:
            kwargs["extra_headers"] = auth
        data = request_json(
            "GitHub",
            f"{self.base}/contents/important_channels.json?{query}",
            **kwargs,
        )
        if not isinstance(data, dict) or not isinstance(data.get("channels"), list):
            raise ServiceError("GitHub")
        out = []
        for item in data["channels"][:50]:
            if isinstance(item, str):
                cleaned = item.strip()
                if cleaned and len(cleaned) <= 80 and not any(ord(c) < 32 for c in cleaned):
                    out.append(cleaned)
        return out

    def latest_run(self):
        query = urlencode({"branch": self.config.branch, "per_page": 1})
        auth = self._api_auth()
        data = (
            request_json(
                "GitHub",
                f"{self.base}/actions/workflows/main.yml/runs?{query}",
                extra_headers=auth,
            )
            if auth
            else request_json("GitHub", f"{self.base}/actions/workflows/main.yml/runs?{query}")
        )
        if not isinstance(data, dict) or not isinstance(data.get("workflow_runs"), list):
            raise ServiceError("GitHub")
        rows = data["workflow_runs"]
        if not rows:
            return {}
        row = rows[0]
        if (
            not isinstance(row, dict)
            or type(row.get("id")) is not int
            or row["id"] <= 0
            or not isinstance(row.get("status"), str)
            or (row.get("conclusion") is not None and not isinstance(row["conclusion"], str))
            or (row.get("run_attempt") is not None and type(row["run_attempt"]) is not int)
        ):
            raise ServiceError("GitHub")
        return {
            key: row.get(key) for key in ("id", "status", "conclusion", "run_attempt", "updated_at")
        }

    def playlist_file(self, filename, *, maximum=4 * 1024 * 1024):
        if not re.fullmatch(
            r"(?:indian/)?(?:[A-Za-z0-9][A-Za-z0-9._-]{0,60}\.m3u8?|lineup\.json)",
            filename,
        ):
            raise ServiceError("GitHub")
        if filename.endswith(("playlist-dvr.m3u", "playlist-en-groups.m3u", "lineup.json")):
            owner, repo = self.config.repository.split("/")
            url = f"https://{owner}.github.io/{repo}/{filename}"
            return request_bytes("GitHub", url, maximum=maximum, timeout=45)
        query = urlencode({"ref": self.config.branch})
        headers = {"Accept": "application/vnd.github.raw+json"}
        auth = self._api_auth()
        if auth:
            headers.update(auth)
        return request_bytes(
            "GitHub",
            f"{self.base}/contents/{filename}?{query}",
            headers=headers,
            maximum=maximum,
            timeout=45,
        )

    def pages_report(self, *, maximum=8 * 1024 * 1024):
        owner, repo = self.config.repository.split("/")
        url = f"https://{owner}.github.io/{repo}/build_report.json"
        return request_json("GitHub", url, maximum=maximum, timeout=45)

    def dispatch_workflow(
        self,
        token,
        *,
        force_check=False,
        playback_checks=False,
        mode="normal",
        dry_run=False,
        skip_indian=False,
    ):
        if not token or not self.config.allow_workflow_dispatch:
            raise ServiceError("GitHub", 403)
        if mode not in {"normal", "quick", "full"}:
            raise ServiceError("GitHub", 400)
        body = json.dumps(
            {
                "ref": self.config.branch,
                "inputs": {
                    "mode": mode,
                    "force_check": bool(force_check),
                    "playback_checks": bool(playback_checks),
                    "dry_run": bool(dry_run),
                    "skip_indian": bool(skip_indian),
                },
            }
        ).encode("utf-8")
        request_bytes(
            "GitHub",
            f"{self.base}/actions/workflows/main.yml/dispatches",
            body=body,
            headers={
                "Accept": "application/vnd.github+json",
                "Content-Type": "application/json",
                "Authorization": f"Bearer {token}",
                "X-GitHub-Api-Version": "2022-11-28",
            },
            method="POST",
            maximum=65536,
            timeout=30,
        )
        return True

    def run_jobs(self, run_id):
        """Public job/step outcomes for one run (used by /status)."""
        if type(run_id) is not int or run_id <= 0:
            raise ServiceError("GitHub")
        auth = self._api_auth()
        url = f"{self.base}/actions/runs/{run_id}/jobs?per_page=10"
        data = request_json("GitHub", url, extra_headers=auth) if auth else request_json("GitHub", url)
        if not isinstance(data, dict) or not isinstance(data.get("jobs"), list):
            raise ServiceError("GitHub")
        jobs = []
        for job in data["jobs"][:10]:
            if not isinstance(job, dict) or not isinstance(job.get("name"), str):
                raise ServiceError("GitHub")
            steps = []
            raw_steps = job.get("steps")
            if isinstance(raw_steps, list):
                for step in raw_steps[:60]:
                    if not isinstance(step, dict) or not isinstance(step.get("name"), str):
                        raise ServiceError("GitHub")
                    conclusion = step.get("conclusion")
                    if conclusion is not None and not isinstance(conclusion, str):
                        raise ServiceError("GitHub")
                    steps.append({"name": step["name"], "conclusion": conclusion})
            conclusion = job.get("conclusion")
            if conclusion is not None and not isinstance(conclusion, str):
                raise ServiceError("GitHub")
            jobs.append({"name": job["name"], "conclusion": conclusion, "steps": steps})
        return jobs

    def bot_version(self):
        """Read local_bot/VERSION from the configured branch (small, bounded)."""
        query = urlencode({"ref": self.config.branch})
        headers = {"Accept": "application/vnd.github.raw+json"}
        auth = self._api_auth()
        if auth:
            headers.update(auth)
        data = request_bytes(
            "GitHub",
            f"{self.base}/contents/local_bot/VERSION?{query}",
            headers=headers,
            maximum=64,
            timeout=30,
        )
        text = data.decode("utf-8", "replace").strip()
        if not re.fullmatch(r"[0-9A-Za-z][0-9A-Za-z._-]{0,31}", text):
            raise ServiceError("GitHub")
        return text

    def latest_release_assets(self):
        """Highest-version stable Android APK and Windows installer assets from Releases.

        Skips drafts and prereleases (e.g. *-test builds) and selects the highest
        version number per platform -- not merely the first release in the API
        list, which is not version-ordered. Android prefers the mainstream
        non-FOSS universal APK. Returns {"android"/"windows": {"tag","asset"}}
        with an entry per category that was found; both may be missing. The
        result is cached for ten minutes so /downloads stays responsive.
        """
        now = time.monotonic()
        if self._release_cache is not None and now - self._release_cache_at < 600:
            return self._release_cache
        query = urlencode({"per_page": 30})
        auth = self._api_auth()
        kwargs = {"maximum": 4 * 1024 * 1024, "timeout": 30}
        if auth:
            kwargs["extra_headers"] = auth
        rows = request_json("GitHub", f"{self.base}/releases?{query}", **kwargs)
        if not isinstance(rows, list) or any(not isinstance(row, dict) for row in rows):
            raise ServiceError("GitHub")
        candidates = {"android": [], "windows": []}
        for row in rows:
            if row.get("draft") is True or row.get("prerelease") is True:
                continue
            tag = row.get("tag_name")
            if not isinstance(tag, str) or not re.fullmatch(r"[\w.-]{1,80}", tag):
                continue
            assets = row.get("assets")
            if not isinstance(assets, list):
                continue
            names = []
            for item in assets:
                if not isinstance(item, dict) or not isinstance(item.get("name"), str):
                    continue
                name = item["name"]
                if re.fullmatch(r"[\w.+-]{1,120}", name):
                    names.append(name)
            android = _pick_android_asset(names)
            if android:
                candidates["android"].append((tag, android))
            windows = _pick_windows_asset(names)
            if windows:
                candidates["windows"].append((tag, windows))
        found = {}
        for key, pairs in candidates.items():
            if pairs:
                tag, asset = max(pairs, key=lambda pair: _version_key(pair[0]))
                found[key] = {"tag": tag, "asset": asset}
        self._release_cache = found
        self._release_cache_at = now
        return found
