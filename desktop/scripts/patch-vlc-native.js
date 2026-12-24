'use strict';

const fs = require('node:fs');
const path = require('node:path');

const EXPECTED_VLC_PLAYER_VERSION = '1.0.2';
const NATIVE_SOURCE_DIRECTORY = path.join('src', 'native');
const PATCH_MARKER = 'VlcRetireMediaPlayer';

// libvlc_media_player_stop() waits for the stream's network and decoder threads. The addon calls it on
// Electron's main thread, which owns the window, so a dead stream froze the whole application. Its event
// callbacks also query libVLC while a stop waits for them, which can never finish.
// The patch gives every stream its own media player, silences the old one, and stops it on a worker thread.
const RETIRE_IMPLEMENTATION = `
static std::mutex &RetiredMutex() {
  static std::mutex *mutex = new std::mutex();
  return *mutex;
}
static std::condition_variable &RetiredChanged() {
  static std::condition_variable *changed = new std::condition_variable();
  return *changed;
}
static int g_retired_players = 0;

void VlcRetireMediaPlayer(PlayerState *state) {
  if (!state || (!state->mp && !state->media)) return;
  // Never detach while holding g_mutex: detaching waits for a running callback, which takes g_mutex.
  VlcDetachAllPlayerEvents(state);
  VlcDetachMediaEvents(state);
  libvlc_media_player_t *mp = nullptr;
  libvlc_media_t *media = nullptr;
  {
    std::lock_guard<std::mutex> lock(g_mutex);
    mp = state->mp;
    media = state->media;
    state->mp = nullptr;
    state->media = nullptr;
    state->drawable_attached = false;
    state->media_parse_started = false;
    state->media_ready_signaled = false;
    state->time_ms = 0;
    state->length_ms = 0;
    state->generation++;
  }
  {
    std::lock_guard<std::mutex> lock(RetiredMutex());
    g_retired_players++;
  }
  std::thread([mp, media]() {
    if (mp && p_libvlc_media_player_stop) p_libvlc_media_player_stop(mp);
    if (mp && p_libvlc_media_player_release) p_libvlc_media_player_release(mp);
    if (media && p_libvlc_media_release) p_libvlc_media_release(media);
    std::lock_guard<std::mutex> lock(RetiredMutex());
    g_retired_players--;
    RetiredChanged().notify_all();
  }).detach();
}

void VlcWaitForRetiredPlayers(int timeout_ms) {
  std::unique_lock<std::mutex> lock(RetiredMutex());
  RetiredChanged().wait_for(lock, std::chrono::milliseconds(timeout_ms),
                            []() { return g_retired_players == 0; });
}

void VlcReleaseMediaPlayer(PlayerState *state) {`;

const REPLACEMENTS = [
  ['embed_win.cc', '#define WIN32_LEAN_AND_MEAN\n#include <windows.h>', '#define NOMINMAX\n#define WIN32_LEAN_AND_MEAN\n#include <windows.h>'],

  ['libvlc_dynload.h', '  bool drawable_attached = false;\n', '  bool drawable_attached = false;\n  /** Changes with every stream, so queued events of an earlier one can be dropped */\n  int generation = 0;\n'],
  ['vlc_state.h', 'void VlcReleaseMediaPlayer(PlayerState *state);\n', `void VlcReleaseMediaPlayer(PlayerState *state);
/** Detaches the current stream and stops it on a worker thread; never call with g_mutex held */
void VlcRetireMediaPlayer(PlayerState *state);
void VlcWaitForRetiredPlayers(int timeout_ms);
`],
  ['vlc_state.cc', '#include "vlc_media_events.h"\n', '#include <chrono>\n#include <condition_variable>\n#include <thread>\n\n#include "vlc_media_events.h"\n'],
  ['vlc_state.cc', '\nvoid VlcReleaseMediaPlayer(PlayerState *state) {', RETIRE_IMPLEMENTATION],

  // Stop, a new source, and quitting all go through the worker.
  ['vlc_binding.cc', `  libvlc_media_player_t *mp = nullptr;
  {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!state->mp) return info.Env().Undefined();
    mp = state->mp;
  }
  p_libvlc_media_player_stop(mp);
`, '  VlcRetireMediaPlayer(state);\n'],
  ['vlc_binding.cc', '  VlcClearPlayerEventHandler(id);\n', '  VlcClearPlayerEventHandler(id);\n  VlcRetireMediaPlayer(VlcFindPlayer(id));\n  VlcWaitForRetiredPlayers(1500);\n'],
  ['vlc_media_util.cc', '  if (!VlcEnsureMediaPlayer(state, error)) {\n', '  if (state->media) VlcRetireMediaPlayer(state);\n  if (!VlcEnsureMediaPlayer(state, error)) {\n'],

  // Only http, https and file links were taken as links; rtsp, rtmp, udp and rtp were opened as file names.
  ['vlc_media_util.cc', `  const bool isUrl = src.rfind("http://", 0) == 0 || src.rfind("https://", 0) == 0 ||
                     src.rfind("file://", 0) == 0;
`, '  const bool isUrl = src.find("://") != std::string::npos;\n'],

  // Callbacks run on libVLC threads that a stop waits for: they must not call back into libVLC.
  ['libvlc_dynload.cc', `      } else if (p_libvlc_media_player_get_time) {
        state->time_ms = p_libvlc_media_player_get_time(state->mp);
      }
      break;
    case libvlc_MediaPlayerPositionChanged:`, '      }\n      break;\n    case libvlc_MediaPlayerPositionChanged:'],
  ['libvlc_dynload.cc', `      } else if (p_libvlc_media_player_get_time) {
        state->time_ms = p_libvlc_media_player_get_time(state->mp);
      }
      break;
    case libvlc_MediaPlayerLengthChanged:`, '      }\n      break;\n    case libvlc_MediaPlayerLengthChanged:'],
  ['libvlc_dynload.cc', `      } else if (p_libvlc_media_player_get_length) {
        state->length_ms = p_libvlc_media_player_get_length(state->mp);
      }
`, '      }\n'],
  ['vlc_events.cc', `      if (trackType == libvlc_track_video && p_libvlc_video_get_track) {
        payload->trackId = p_libvlc_video_get_track(state->mp);
      } else if (trackType == libvlc_track_audio && p_libvlc_audio_get_track) {
        payload->trackId = p_libvlc_audio_get_track(state->mp);
      } else if (trackType == libvlc_track_text && p_libvlc_video_get_spu) {
        payload->trackId = p_libvlc_video_get_spu(state->mp);
      }
`, '      payload->trackId = event->u.media_player_es_changed.i_id;\n'],

  // An event queued by the previous stream must not be taken for one of the new stream.
  ['vlc_events.cc', '  int playerId = -1;\n  int type = 0;\n', '  int playerId = -1;\n  int generation = 0;\n  int type = 0;\n'],
  ['vlc_events.cc', '    payload->playerId = playerId;\n', '    payload->playerId = playerId;\n    payload->generation = state->generation;\n'],
  ['vlc_events.cc', '    Napi::HandleScope scope(env);\n', `    {
      std::lock_guard<std::mutex> lock(g_mutex);
      const PlayerState *current = VlcFindPlayer(data->playerId);
      if (!current || current->generation != data->generation) {
        delete data;
        return;
      }
    }
    Napi::HandleScope scope(env);
`],
];

function patchVlcNative(addonRoot = path.resolve(__dirname, '..', 'node_modules', 'electron-vlc-player')) {
  const addonPackage = JSON.parse(fs.readFileSync(path.join(addonRoot, 'package.json'), 'utf8'));
  if (addonPackage.version !== EXPECTED_VLC_PLAYER_VERSION) {
    throw new Error(`Expected electron-vlc-player ${EXPECTED_VLC_PLAYER_VERSION}; found ${addonPackage.version}. Review the native source patch before upgrading.`);
  }

  const directory = path.join(addonRoot, NATIVE_SOURCE_DIRECTORY);
  const sources = new Map();
  const load = file => {
    if (!sources.has(file)) sources.set(file, fs.readFileSync(path.join(directory, file), 'utf8').replace(/\r\n/g, '\n'));
    return sources.get(file);
  };
  if (load('vlc_state.cc').includes(PATCH_MARKER)) return false;

  // Check every replacement before writing, so an unknown layout is never left half patched.
  for (const [file, find, replacement] of REPLACEMENTS) {
    const source = load(file);
    const at = source.indexOf(find);
    if (at === -1 || source.indexOf(find, at + 1) !== -1) {
      throw new Error(`Could not find exactly one expected block in ${file}; refusing to patch an unknown source layout: ${find.trim().split('\n')[0]}`);
    }
    sources.set(file, source.slice(0, at) + replacement + source.slice(at + find.length));
  }
  for (const [file, source] of sources) fs.writeFileSync(path.join(directory, file), source, 'utf8');
  console.log(`Patched electron-vlc-player ${EXPECTED_VLC_PLAYER_VERSION}: Windows header fix, stopping streams off the main thread, and network links of every kind.`);
  return true;
}

if (require.main === module) patchVlcNative();

module.exports = { patchVlcNative, REPLACEMENTS };
