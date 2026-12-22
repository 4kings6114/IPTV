'use strict';

const fs = require('node:fs');
const path = require('node:path');

const EXPECTED_VLC_PLAYER_VERSION = '1.0.2';
const WINDOWS_SOURCE_RELATIVE_PATH = path.join('src', 'native', 'embed_win.cc');

function patchVlcNativeWindowsHeader(addonRoot = path.resolve(__dirname, '..', 'node_modules', 'electron-vlc-player')) {
  const packagePath = path.join(addonRoot, 'package.json');
  const addonPackage = JSON.parse(fs.readFileSync(packagePath, 'utf8'));
  if (addonPackage.version !== EXPECTED_VLC_PLAYER_VERSION) {
    throw new Error(`Expected electron-vlc-player ${EXPECTED_VLC_PLAYER_VERSION}; found ${addonPackage.version}. Review the Windows source patch before upgrading.`);
  }

  const sourcePath = path.join(addonRoot, WINDOWS_SOURCE_RELATIVE_PATH);
  const source = fs.readFileSync(sourcePath, 'utf8');
  const windowsInclude = source.indexOf('#include <windows.h>');
  if (windowsInclude < 0) {
    throw new Error(`Could not find the expected Windows header in ${sourcePath}.`);
  }
  if (source.slice(0, windowsInclude).includes('#define NOMINMAX')) {
    return false;
  }

  const includeBlock = /#define WIN32_LEAN_AND_MEAN(\r?\n)#include <windows\.h>/;
  if (!includeBlock.test(source)) {
    throw new Error(`Could not find the expected Windows include block in ${sourcePath}; refusing to patch an unknown source layout.`);
  }

  const patchedSource = source.replace(includeBlock, (_match, newline) =>
    `#define NOMINMAX${newline}#define WIN32_LEAN_AND_MEAN${newline}#include <windows.h>`);
  fs.writeFileSync(sourcePath, patchedSource, 'utf8');
  console.log('Applied guarded NOMINMAX compatibility fix to electron-vlc-player 1.0.2 for Windows native builds.');
  return true;
}

if (require.main === module) {
  patchVlcNativeWindowsHeader();
}

module.exports = { patchVlcNativeWindowsHeader };
